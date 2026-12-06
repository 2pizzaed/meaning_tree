package org.vstu.meaningtree.utils.analysis.types;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.nodes.Expression;
import org.vstu.meaningtree.nodes.Type;
import org.vstu.meaningtree.nodes.expressions.BinaryExpression;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.Literal;
import org.vstu.meaningtree.nodes.expressions.ParenthesizedExpression;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.identifiers.SelfReference;
import org.vstu.meaningtree.nodes.expressions.other.AssignmentExpression;
import org.vstu.meaningtree.nodes.expressions.other.IndexExpression;
import org.vstu.meaningtree.nodes.expressions.other.MemberAccess;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerUnpackOp;
import org.vstu.meaningtree.nodes.types.UserType;
import org.vstu.meaningtree.nodes.types.builtin.BooleanType;
import org.vstu.meaningtree.nodes.types.builtin.NumericType;
import org.vstu.meaningtree.nodes.types.builtin.PointerType;
import org.vstu.meaningtree.nodes.types.builtin.ReferenceType;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionCompatibility;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionKind;
import org.vstu.meaningtree.utils.analysis.types.conversion.ConversionSiteKind;
import org.vstu.meaningtree.utils.analysis.types.conversion.TypeConversionSemantics;
import org.vstu.meaningtree.utils.scopes.ScopeTable;

import java.util.Optional;

/** Standard conversions between C++ arithmetic types. */
public final class CppTypeConversionSemantics implements TypeConversionSemantics {
    @Override
    public @NotNull Optional<ConversionCompatibility> overrideCompatibility(
            @NotNull Type source,
            @NotNull Type target,
            @NotNull ConversionKind kind,
            @Nullable ConversionSiteKind siteKind,
            @Nullable Expression value,
            @NotNull ScopeTable scope) {
        if (isArithmetic(source) && isArithmetic(target)) {
            return Optional.of(ConversionCompatibility.COMPATIBLE);
        }
        return Optional.empty();
    }

    /**
     * Указатель {@code nullptr} принимает всегда. Об остальном молчим: литерал может быть и
     * {@code NULL}, а это целый ноль ({@code int x = NULL;} компилируется), и пользовательские
     * типы бывают конструируемы из указателя ({@code std::unique_ptr}).
     */
    @Override
    public @NotNull ConversionCompatibility nullCompatibility(@NotNull Type target) {
        return target instanceof PointerType ? ConversionCompatibility.COMPATIBLE : ConversionCompatibility.UNKNOWN;
    }

    /**
     * [dcl.init.ref]: {@code const T&} принимает всё, что неявно приводится к {@code T}, в том
     * числе временное значение. {@code T&} без {@code const} привязывается только к объекту
     * (lvalue) того же типа или потомка: {@code int&} не принимает ни {@code 1}, ни
     * {@code double}, ни {@code const int}. Объект ли значение, видно по выражению; без него
     * ответ неизвестен.
     */
    @Override
    public @NotNull ConversionCompatibility referenceCompatibility(
            @NotNull Type source,
            @NotNull ReferenceType target,
            @NotNull ConversionKind kind,
            @Nullable Expression value,
            @NotNull ScopeTable scope,
            @NotNull ConversionCompatibility underlying) {
        Type referenced = target.getTargetType();
        if (kind == ConversionKind.EXPLICIT || referenced.isConst()
                || underlying != ConversionCompatibility.COMPATIBLE) {
            return underlying;
        }
        Type object = source instanceof ReferenceType reference ? reference.getTargetType() : source;
        boolean sameOrDerived = object.equalsIgnoring(referenced, VALUE_NEUTRAL_MODIFIERS)
                || object instanceof UserType derived && referenced instanceof UserType base
                    && scope.isSubtypeOf(derived, base);
        if (!sameOrDerived || object.isConst()) {
            return ConversionCompatibility.INCOMPATIBLE;
        }
        // Выражение ссылочного типа — всегда объект: переменная-ссылка, вызов get() у int& get()
        if (source instanceof ReferenceType) {
            return ConversionCompatibility.COMPATIBLE;
        }
        return valueCategory(value);
    }

    /**
     * Объект ли значение не ссылочного типа: переменная, поле, элемент массива, разыменование,
     * присваивание. Литерал, результат арифметики и вызов функции, возвращающей значение, —
     * временные. Прочие выражения здесь не разбираются, поэтому о них ответ неизвестен.
     */
    private static ConversionCompatibility valueCategory(@Nullable Expression value) {
        if (value instanceof ParenthesizedExpression parenthesized) {
            return valueCategory(parenthesized.getExpression());
        }
        if (value instanceof Identifier && !(value instanceof SelfReference)
                || value instanceof MemberAccess || value instanceof IndexExpression
                || value instanceof PointerUnpackOp || value instanceof AssignmentExpression) {
            return ConversionCompatibility.COMPATIBLE;
        }
        if (value instanceof Literal || value instanceof BinaryExpression || value instanceof FunctionCall) {
            return ConversionCompatibility.INCOMPATIBLE;
        }
        return ConversionCompatibility.UNKNOWN;
    }

    private boolean isArithmetic(Type type) {
        return type instanceof NumericType || type instanceof BooleanType;
    }
}
