package org.vstu.meaningtree.utils.analysis.types;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.literals.IntegerLiteral;
import org.vstu.meaningtree.nodes.types.NoReturn;
import org.vstu.meaningtree.nodes.types.TypeModifier;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionCompatibility;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionKind;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionSiteKind;
import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionSemantics;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.Optional;

/** Primitive and boxing conversion contexts defined by the Java language. */
public final class JavaTypeConversionSemantics implements TypeConversionSemantics {
    @Override
    public @NotNull Optional<ConversionCompatibility> overrideCompatibility(
            @NotNull Type source,
            @NotNull Type target,
            @NotNull ConversionKind kind,
            @Nullable ConversionSiteKind siteKind,
            @Nullable Expression value,
            @NotNull ScopeTable scope) {
        if (!isPrimitive(source) || !isPrimitive(target)) {
            return Optional.empty();
        }
        if (source.isBoxed() || target.isBoxed()) {
            return Optional.of(boxingCompatibility(source, target, siteKind, value));
        }
        return Optional.of(primitiveCompatibility(source, target, kind, siteKind, value));
    }

    /**
     * В Java {@code null} принимает любой ссылочный тип, в том числе упакованный примитив, и не
     * принимает примитив и {@code void}.
     */
    @Override
    public @NotNull ConversionCompatibility nullCompatibility(@NotNull Type target) {
        boolean primitive = isPrimitive(target) && !target.isBoxed();
        return verdict(!primitive && !(target instanceof NoReturn));
    }

    private ConversionCompatibility primitiveCompatibility(
            Type source,
            Type target,
            ConversionKind kind,
            @Nullable ConversionSiteKind siteKind,
            @Nullable Expression value) {
        if (source.equalsIgnoring(target, VALUE_NEUTRAL_MODIFIERS)) {
            return ConversionCompatibility.COMPATIBLE;
        }
        if (source instanceof BooleanType || target instanceof BooleanType) {
            return ConversionCompatibility.INCOMPATIBLE;
        }
        if (source instanceof CharacterType && target instanceof CharacterType) {
            return ConversionCompatibility.COMPATIBLE;
        }
        if (!(source instanceof NumericType) || !(target instanceof NumericType)) {
            return ConversionCompatibility.INCOMPATIBLE;
        }
        if (kind == ConversionKind.EXPLICIT) {
            return ConversionCompatibility.COMPATIBLE;
        }
        if (isWideningNumericConversion(source, target)) {
            return ConversionCompatibility.COMPATIBLE;
        }
        return verdict(isConstantNarrowing(source, target, siteKind, value));
    }

    /**
     * Преобразования с упакованным примитивом (JLS 5.1.7, 5.1.8, 5.2, 5.5). Они строже
     * примитивных и одинаковы для явного и неявного вида: приведение не открывает ни сужения
     * распакованного значения, ни перехода между разными обёртками — {@code (Long) 1} и
     * {@code (byte) integerObject} не компилируются.
     * <ul>
     *     <li>обёртка в обёртку — только та же самая;</li>
     *     <li>распаковка — в тот же примитив или с последующим расширением;</li>
     *     <li>упаковка — только из того же примитива, кроме константы, суженной при
     *     присваивании до {@code Byte}, {@code Short} или {@code Character}.</li>
     * </ul>
     */
    private ConversionCompatibility boxingCompatibility(
            Type source,
            Type target,
            @Nullable ConversionSiteKind siteKind,
            @Nullable Expression value) {
        if (source.isBoxed() && target.isBoxed()) {
            return verdict(source.equalsIgnoring(target, VALUE_NEUTRAL_MODIFIERS));
        }
        if (source.isBoxed()) {
            Type unboxed = unboxed(source);
            return verdict(unboxed.equalsIgnoring(target, VALUE_NEUTRAL_MODIFIERS) || isWideningNumericConversion(unboxed, target));
        }
        Type unboxedTarget = unboxed(target);
        return verdict(source.equalsIgnoring(unboxedTarget, VALUE_NEUTRAL_MODIFIERS)
                || isConstantNarrowing(source, unboxedTarget, siteKind, value));
    }

    private static Type unboxed(Type type) {
        return type.without(TypeModifier.BOXED);
    }

    /**
     * Сужение константного выражения при присваивании (JLS 5.2): {@code byte small = 1;}
     * допустим, хотя {@code int -> byte} расширением не является. Правило контекстное — тот же
     * переход в аргументе вызова запрещён, — поэтому оно опирается на место преобразования и на
     * само значение, а не только на типы.
     */
    private boolean isConstantNarrowing(
            Type source,
            Type target,
            ConversionSiteKind siteKind,
            Expression value) {
        if (siteKind != ConversionSiteKind.INITIALIZER && siteKind != ConversionSiteKind.ASSIGNMENT) {
            return false;
        }
        if (!(source instanceof IntType sourceInt) || sourceInt.isUnsigned || sourceInt.getBitsize() > 32) {
            return false;
        }
        if (!(value instanceof IntegerLiteral literal)) {
            return false;
        }
        long constant = literal.getValue().longValue();
        if (target instanceof CharacterType characterType) {
            return fits(constant, characterType.getBitsize(), true);
        }
        return target instanceof IntType targetInt
                && targetInt.getBitsize() < 32
                && fits(constant, targetInt.getBitsize(), targetInt.isUnsigned);
    }

    private boolean fits(long value, int bitsize, boolean unsigned) {
        if (unsigned) {
            return value >= 0 && value < (1L << bitsize);
        }
        long bound = 1L << (bitsize - 1);
        return value >= -bound && value < bound;
    }

    private boolean isPrimitive(Type type) {
        return type instanceof NumericType || type instanceof BooleanType;
    }

    private boolean isWideningNumericConversion(Type source, Type target) {
        if (source instanceof FloatType sourceFloat) {
            return target instanceof FloatType targetFloat
                    && sourceFloat.getBitsize() == 32
                    && targetFloat.getBitsize() == 64;
        }
        if (source instanceof CharacterType) {
            return isSignedJavaInt(target, 32, 64) || target instanceof FloatType;
        }
        if (!(source instanceof IntType sourceInt) || sourceInt.isUnsigned) {
            return false;
        }
        if (target instanceof FloatType) {
            return true;
        }
        if (!(target instanceof IntType targetInt) || targetInt.isUnsigned) {
            return false;
        }
        return switch (sourceInt.getBitsize()) {
            case 8 -> isOneOf(targetInt.getBitsize(), 16, 32, 64);
            case 16 -> isOneOf(targetInt.getBitsize(), 32, 64);
            case 32 -> targetInt.getBitsize() == 64;
            default -> false;
        };
    }

    private boolean isSignedJavaInt(Type type, int... bitSizes) {
        return type instanceof IntType intType
                && !intType.isUnsigned
                && isOneOf(intType.getBitsize(), bitSizes);
    }

    private boolean isOneOf(int value, int... candidates) {
        for (int candidate : candidates) {
            if (candidate == value) {
                return true;
            }
        }
        return false;
    }

    private static ConversionCompatibility verdict(boolean allowed) {
        return allowed ? ConversionCompatibility.COMPATIBLE : ConversionCompatibility.INCOMPATIBLE;
    }
}
