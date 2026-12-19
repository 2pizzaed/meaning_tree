package org.vstu.meaningtree.serializers.json;

import com.google.gson.*;
import org.jetbrains.annotations.NotNull;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.exceptions.MeaningTreeSerializationException;
import org.vstu.meaningtree.iterators.utils.NodeReference;
import org.vstu.meaningtree.nodes.*;
import org.vstu.meaningtree.nodes.declarations.*;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;
import org.vstu.meaningtree.nodes.declarations.components.InheritanceSpecifier;
import org.vstu.meaningtree.nodes.declarations.components.PropertyAccessor;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.definitions.*;
import org.vstu.meaningtree.nodes.definitions.components.DefinitionArgument;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.ParenthesizedExpression;
import org.vstu.meaningtree.nodes.expressions.bitwise.*;
import org.vstu.meaningtree.nodes.expressions.calls.ConstructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.DestructorCall;
import org.vstu.meaningtree.nodes.expressions.calls.FunctionCall;
import org.vstu.meaningtree.nodes.expressions.calls.MethodCall;
import org.vstu.meaningtree.nodes.expressions.comparison.*;
import org.vstu.meaningtree.nodes.expressions.comprehensions.Comprehension;
import org.vstu.meaningtree.nodes.expressions.comprehensions.ContainerBasedComprehension;
import org.vstu.meaningtree.nodes.expressions.comprehensions.RangeBasedComprehension;
import org.vstu.meaningtree.nodes.expressions.identifiers.*;
import org.vstu.meaningtree.nodes.expressions.literals.*;
import org.vstu.meaningtree.nodes.expressions.logical.*;
import org.vstu.meaningtree.nodes.expressions.math.*;
import org.vstu.meaningtree.nodes.expressions.newexpr.ArrayNewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.PlacementNewExpression;
import org.vstu.meaningtree.nodes.expressions.other.*;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerMemberAccess;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerPackOp;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerUnpackOp;
import org.vstu.meaningtree.nodes.expressions.unary.*;
import org.vstu.meaningtree.nodes.interfaces.Callable;
import org.vstu.meaningtree.utils.analysis.symbols.CallResolution;
import org.vstu.meaningtree.nodes.interfaces.NestedDeclaration;
import org.vstu.meaningtree.nodes.io.*;
import org.vstu.meaningtree.nodes.memory.MemoryAllocationCall;
import org.vstu.meaningtree.nodes.memory.MemoryFreeCall;
import org.vstu.meaningtree.nodes.modules.*;
import org.vstu.meaningtree.nodes.statements.*;
import org.vstu.meaningtree.nodes.statements.assignments.AssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.ChainedAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.ListUnpackingAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.MultipleAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.conditions.IfStatement;
import org.vstu.meaningtree.nodes.statements.conditions.SwitchStatement;
import org.vstu.meaningtree.nodes.statements.conditions.components.BasicCaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.ConditionBranch;
import org.vstu.meaningtree.nodes.statements.conditions.components.DefaultCaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.FallthroughCaseBlock;
import org.vstu.meaningtree.nodes.statements.conditions.components.MatchValueCaseBlock;
import org.vstu.meaningtree.nodes.statements.exceptions.ExceptionCatchStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.RaiseExceptionStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.components.CatchClause;
import org.vstu.meaningtree.nodes.statements.loops.*;
import org.vstu.meaningtree.nodes.statements.loops.control.BreakStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.ContinueStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.GotoStatement;
import org.vstu.meaningtree.nodes.types.*;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.nodes.types.containers.ArrayType;
import org.vstu.meaningtree.nodes.types.containers.DictionaryType;
import org.vstu.meaningtree.nodes.types.containers.PlainCollectionType;
import org.vstu.meaningtree.nodes.types.containers.components.Shape;
import org.vstu.meaningtree.serializers.model.Serializer;
import org.vstu.meaningtree.utils.BytePosition;
import org.vstu.meaningtree.utils.Label;
import org.vstu.meaningtree.utils.SourceMap;
import org.vstu.meaningtree.utils.TransliterationUtils;
import org.vstu.meaningtree.utils.analysis.expressions.ExpressionValueEstimate;
import org.vstu.meaningtree.utils.scopes.OverloadGroup;
import org.vstu.meaningtree.utils.scopes.ScopeTable;
import org.vstu.meaningtree.utils.scopes.ScopeTableElement;
import org.vstu.meaningtree.utils.tokens.*;

import java.util.List;
import java.util.Collection;
import java.util.Objects;

/**
   Читаемая схема JSON-формата, порождаемого этим сериализатором (все документы,
   узлы, перечисления и их поля), описана в файле docs/references/json-format.d.ts
   в виде деклараций TypeScript. Файл не участвует в сборке и служит документацией:
   его удобно подключить в редакторе, чтобы получить автодополнение и проверку
   структуры дерева.

   Важно: при любом изменении этого сериализатора (добавление или удаление узла,
   переименование поля, изменение набора значений перечисления) схему нужно
   исправить или дописать синхронно. То же касается JsonNodeTypeClassMapper,
   задающего имена узлов, и JsonDeserializer, который должен уметь читать
   описанный формат.

   <p>Поле модели, помеченное {@link NodeReference}, не является структурным потомком.
   Если такая ссылка сериализуется полным узлом, имя JSON-поля обязано оканчиваться на
   {@code _ref}, чтобы потребители не включали ссылочную ветвь в индекс дерева. Ссылки,
   представленные только числовым id, используют суффикс {@code _id} или {@code _ids}.
*/
public class JsonSerializer implements Serializer<JsonObject> {
    /* -----------------------------
    |      Tree and source map      |
    ------------------------------ */

    @Override
    public JsonObject serialize(MeaningTree mt) {
        JsonObject root = new JsonObject();
        root.addProperty("type", "meaning_tree");
        root.addProperty("unique_hash", mt.hashCode());
        root.add("root_node", serialize(mt.getRootNode()));
        var allLabels = mt.getAllLabels();
        if (!allLabels.isEmpty()) {
            root.add("labels", serializeLabels(allLabels));
        }
        return root;
    }

    @Override
    public JsonObject serialize(SourceMap sourceMap) {
        JsonObject root = new JsonObject();
        root.addProperty("type", "source_map");
        root.add("origin", serialize(sourceMap.root()));
        root.addProperty("source_code", sourceMap.code());
        root.addProperty("language", sourceMap.language());
        JsonObject map = new JsonObject();
        for (var entry : sourceMap.bytePositions().entrySet()) {
            var pair = new JsonArray();
            pair.add(entry.getValue().getLeft());
            pair.add(entry.getValue().getRight());
            map.add(entry.getKey().toString(), pair);
        }
        root.add("byte_positions", map);
        root.add("render_scope_table", serialize(sourceMap.renderScopeTable()));
        if (sourceMap.originScopeTable() != null) {
            root.add("origin_scope_table", serialize(sourceMap.originScopeTable()));
        }
        JsonObject metrics = new JsonObject();
        for (var entry : sourceMap.metrics().entrySet()) {
            metrics.add(entry.getKey(), new JsonPrimitive(entry.getValue()));
        }
        root.add("metrics", metrics);
        if (sourceMap.projectRootPath() != null) {
            root.addProperty("project_root_path", sourceMap.projectRootPath());
        }
        if (sourceMap.projectFileRelPath() != null) {
            root.addProperty("project_file_rel_path", sourceMap.projectFileRelPath());
        }

        return root;
    }

    public JsonObject serialize(ScopeTable scopeTable) {
        JsonObject root = new JsonObject();
        root.addProperty("type", "scope_table");
        root.addProperty("current_scope_id", scopeTable.currentScopeId());
        root.addProperty("assignment_binding", scopeTable.getAssignmentBinding().name());
        root.addProperty("allocation_result", scopeTable.getAllocationResult().name());

        JsonObject symbols = new JsonObject();
        // Одно имя может нести несколько деклараций (перегрузки), поэтому на имя приходится
        // столько элементов массива, сколько у него деклараций. Форма элемента не меняется,
        // и десериализатор читает их тем же циклом, что и раньше.
        JsonArray declarations = new JsonArray();
        for (var entry : scopeTable.allDeclarations().entrySet()) {
            for (var declaration : entry.getValue()) {
                JsonObject item = new JsonObject();
                item.add("name", serializeScopeIdentifier(entry.getKey()));
                item.add("declaration", serializeScopeNode(declaration));
                declarations.add(item);
            }
        }
        symbols.add("declarations", declarations);

        JsonArray definitions = new JsonArray();
        for (var entry : scopeTable.allDefinitions().entrySet()) {
            JsonObject item = new JsonObject();
            item.add("declaration", serializeScopeNode(entry.getKey()));
            item.add("definition", serializeScopeNode(entry.getValue()));
            definitions.add(item);
        }
        symbols.add("definitions", definitions);
        symbols.add("overload_groups", serializeOverloadGroups(scopeTable));
        root.add("symbols", symbols);

        JsonObject types = new JsonObject();
        JsonArray declaredTypes = new JsonArray();
        for (var entry : scopeTable.allTypes().entrySet()) {
            JsonObject item = new JsonObject();
            item.add("name", serializeScopeIdentifier(entry.getKey()));
            item.add("type_ref", serialize(entry.getValue()));
            declaredTypes.add(item);
        }
        types.add("declared_types", declaredTypes);

        JsonArray typeDeclarations = new JsonArray();
        for (var entry : scopeTable.allTypeDeclarations().entrySet()) {
            JsonObject item = new JsonObject();
            item.add("type_ref", serialize(entry.getKey()));
            item.add("declaration", serializeScopeNode(entry.getValue()));
            typeDeclarations.add(item);
        }
        types.add("type_declarations", typeDeclarations);
        types.add("hierarchy", serializeTypeHierarchy(scopeTable));
        root.add("types", types);

        JsonObject importIndex = new JsonObject();
        JsonArray imports = new JsonArray();
        for (Import importNode : scopeTable.allImports()) {
            imports.add(serializeScopeImport(importNode));
        }
        importIndex.add("items", imports);
        root.add("imports", importIndex);
        root.add("scopes", serializeScopes(scopeTable));

        return root;
    }

    /**
     * Группы перегрузок. Индекс членов типа отдельно не пишется: он полностью восстанавливается
     * из групп, у которых есть владелец, а два независимых представления одного факта неминуемо
     * разошлись бы.
     */
    private JsonArray serializeOverloadGroups(ScopeTable scopeTable) {
        JsonArray groups = new JsonArray();
        for (OverloadGroup group : scopeTable.overloadGroups()) {
            JsonObject item = new JsonObject();
            item.addProperty("scope_id", group.scopeId());
            item.add("name", serializeScopeIdentifier(group.name()));
            item.addProperty("kind", enumToValue(group.kind()));
            item.add("owner", group.owner() == null ? JsonNull.INSTANCE : serialize(group.owner()));

            JsonArray declarations = new JsonArray();
            for (FunctionDeclaration declaration : group.declarations()) {
                declarations.add(serializeScopeNode(declaration));
            }
            item.add("declarations", declarations);
            groups.add(item);
        }
        return groups;
    }

    private JsonArray serializeScopes(ScopeTable scopeTable) {
        JsonArray scopes = new JsonArray();
        for (ScopeTableElement scope : scopeTable.allScopes()) {
            JsonObject item = new JsonObject();
            item.addProperty("id", scope.getId());
            if (scope.getParent() != null) {
                item.addProperty("parent_id", scope.getParent().getId());
            } else {
                item.add("parent_id", JsonNull.INSTANCE);
            }
            if (scope.getOwner() != null) {
                item.addProperty("owner_ast_id", scope.getOwner().getId());
            } else {
                item.add("owner_ast_id", JsonNull.INSTANCE);
            }

            JsonArray variables = new JsonArray();
            for (var entry : scope.allVariables().entrySet()) {
                JsonObject variable = new JsonObject();
                variable.add("name", serializeScopeIdentifier(entry.getKey()));
                variable.add("type_ref", serialize(entry.getValue()));
                VariableDeclaration declaration = scope.allVariableDeclarations().get(entry.getKey());
                if (declaration != null) {
                    variable.add("declaration", serializeScopeNode(declaration));
                }
                variables.add(variable);
            }
            item.add("variables", variables);

            JsonArray declarations = new JsonArray();
            for (var entry : scope.allDeclarations().entrySet()) {
                for (var scopeDeclaration : entry.getValue()) {
                    JsonObject declaration = new JsonObject();
                    declaration.add("name", serializeScopeIdentifier(entry.getKey()));
                    declaration.add("declaration", serializeScopeNode(scopeDeclaration));
                    declarations.add(declaration);
                }
            }
            item.add("declarations", declarations);

            JsonArray declaredTypes = new JsonArray();
            for (var entry : scope.allTypes().entrySet()) {
                JsonObject type = new JsonObject();
                type.add("name", serializeScopeIdentifier(entry.getKey()));
                type.add("type_ref", serialize(entry.getValue()));
                declaredTypes.add(type);
            }
            item.add("declared_types", declaredTypes);

            JsonArray typeDeclarations = new JsonArray();
            for (var entry : scope.allTypeDeclarations().entrySet()) {
                JsonObject typeDeclaration = new JsonObject();
                typeDeclaration.add("type_ref", serialize(entry.getKey()));
                typeDeclaration.add("declaration", serializeScopeNode(entry.getValue()));
                typeDeclarations.add(typeDeclaration);
            }
            item.add("type_declarations", typeDeclarations);

            JsonArray rebinds = new JsonArray();
            for (var entry : scope.allRebinds().entrySet()) {
                JsonObject rebind = new JsonObject();
                rebind.add("name", serializeScopeIdentifier(entry.getKey()));
                rebind.addProperty("scope_id", entry.getValue().getId());
                rebinds.add(rebind);
            }
            item.add("rebinds", rebinds);

            scopes.add(item);
        }
        return scopes;
    }

    private JsonArray serializeTypeHierarchy(ScopeTable scopeTable) {
        JsonArray hierarchy = new JsonArray();
        for (var entry : scopeTable.userTypeHierarchy().entrySet()) {
            JsonObject item = new JsonObject();
            item.add("type_ref", serialize(entry.getKey()));

            JsonArray parents = new JsonArray();
            for (var parent : entry.getValue()) {
                JsonObject serialized = serialize(parent);
                if (scopeTable.typeHierarchy().isVirtualParent(entry.getKey(), parent)) serialized.addProperty("is_virtual", true);
                parents.add(serialized);
            }
            item.add("parents", parents);
            hierarchy.add(item);
        }
        return hierarchy;
    }

    private JsonObject serializeScopeNode(Node node) {
        JsonObject json = new JsonObject();
        if (node == null) {
            return json;
        }

        json.addProperty("node_type", JsonNodeTypeClassMapper.getTypeForNode(node));
        json.addProperty("ast_id", node.getId());

        if (node instanceof Declaration declaration) {
            String identifier = declarationIdentifier(declaration);
            if (identifier != null) {
                json.addProperty("identifier", identifier);
            }
            if (declaration instanceof NestedDeclaration<?> nested && nested.getParentDeclaration() != null) {
                json.addProperty("parent_declaration_ast_id", nested.getParentDeclaration().getId());
            }
        } else if (node instanceof Definition definition) {
            String identifier = declarationIdentifier(definition.getDeclaration());
            if (identifier != null) {
                json.addProperty("identifier", identifier);
            }
            json.addProperty("declaration_ast_id", definition.getDeclaration().getId());
        } else if (node instanceof Type type) {
            json.addProperty("repr_name", type.internalRepresentation());
            json.addProperty("is_const", type.isConst());
            json.addProperty("is_forward_reference", type.isForwardReference());
            json.addProperty("is_boxed", type.isBoxed());
            json.addProperty("is_nullable", type.isNullable());
        } else if (node instanceof Identifier identifier) {
            json.add("identifier", serializeScopeIdentifier(identifier));
        }

        return withNodeMetadata(node, json);
    }

    private JsonObject serializeScopeImport(Import importNode) {
        JsonObject json = serializeScopeNode(importNode);
        switch (importNode) {
            case ImportMembersFromModule memberImport -> {
                json.addProperty("module_name", memberImport.getModuleName().internalRepresentation());
                JsonArray members = new JsonArray();
                for (Identifier member : memberImport.getMembers()) {
                    members.add(member.internalRepresentation());
                }
                json.add("members", members);
                json.addProperty("is_static", memberImport instanceof StaticImportMembersFromModule);
                json.addProperty("all_content_include", false);
            }
            case ImportModule moduleImport -> {
                json.addProperty("module_name", moduleImport.getModuleName().internalRepresentation());
                json.addProperty("is_static", moduleImport instanceof StaticImportAll);
                json.addProperty("all_content_include", false);
            }
            case Include include -> {
                json.addProperty("file_name", include.getFileName().getUnescapedValue());
                json.addProperty("is_static", false);
                json.addProperty("all_content_include", true);
            }
            case ImportModules modules -> {
                JsonArray moduleNames = new JsonArray();
                for (Identifier moduleName : modules.getModulesNames()) {
                    moduleNames.add(moduleName.internalRepresentation());
                }
                json.add("modules", moduleNames);
                json.addProperty("is_static", false);
                json.addProperty("all_content_include", false);
            }
            default -> {
            }
        }
        return json;
    }

    private JsonElement serializeScopeIdentifier(Identifier identifier) {
        if (identifier == null) {
            return JsonNull.INSTANCE;
        }
        return new JsonPrimitive(identifier.internalRepresentation());
    }

    private String declarationIdentifier(Declaration declaration) {
        return switch (declaration) {
            case ClassDeclaration classDeclaration -> classDeclaration.getName().internalRepresentation();
            case FunctionDeclaration functionDeclaration -> functionDeclaration.getName().internalRepresentation();
            case EnumDeclaration enumDeclaration -> enumDeclaration.getName().internalRepresentation();
            case VariableDeclaration variableDeclaration -> variableDeclaration.getFirstDeclarator() == null
                    ? null
                    : variableDeclaration.getFirstDeclarator().getIdentifier().getName();
            case SeparatedVariableDeclaration separatedVariableDeclaration -> separatedVariableDeclaration.getDeclarations().isEmpty()
                    ? null
                    : declarationIdentifier(separatedVariableDeclaration.getDeclarations().getFirst());
            case DeclarationArgument declarationArgument ->
                    declarationArgument.hasName() ? declarationArgument.getName().getName() : null;
            case PackageDeclaration packageDeclaration -> packageDeclaration.getPackageName().internalRepresentation();
            default -> null;
        };
    }

    /* -----------------------------
    |            Tokens             |
    ------------------------------ */

    @Override
    public JsonObject serialize(TokenList tokenList) {
        JsonObject root = new JsonObject();
        root.addProperty("type", "tokens");
        JsonArray array = new JsonArray();
        for (Token t : tokenList) {
            array.add(serialize(t));
        }
        root.add("items", array);
        return root;
    }

    @Override
    public JsonObject serialize(Token token) {
        if (token == null) {
            return null;
        }
        JsonObject root = new JsonObject();
        root.addProperty("type", TransliterationUtils.camelToSnake(token.getClass().getSimpleName()));
        root.addProperty("is_pseudo", token instanceof PseudoToken);
        if (token instanceof PseudoToken p) {
            root.add("metadata", gson.toJsonTree(p.getAttribute()));
            if (token instanceof Whitespace wp) {
                root.addProperty("has_newlines", wp.hasNewLines());
            }
        }
        if (token instanceof ComplexOperatorToken complexOperatorToken) {
            root.addProperty("token_position", complexOperatorToken.positionOfToken);
            JsonArray tokenValues = new JsonArray();
            for (var t : complexOperatorToken.complexTokenValues) {tokenValues.add(t);}
            root.add("token_values",  tokenValues);
        }

        if (token instanceof OperatorToken operator) {
            root.addProperty("precedence", operator.precedence);
            root.addProperty("associativity", enumToValue(operator.assoc));
            root.addProperty("arity", enumToValue(operator.arity));
            root.addProperty("is_strict_order", operator.isStrictOrder);
            root.addProperty("first_evaluated_operand", enumToValue(operator.getFirstOperandToEvaluation()));
            root.addProperty("optype_metadata", enumToValue(operator.additionalOpType));
        }

        if (token instanceof OperandToken operand) {
            root.addProperty("operand_of", operand.operandOf() != null ? operand.operandOf().getId() : null);
            root.addProperty("operand_pos", enumToValue(operand.operandPosition()));
        }

        root.addProperty("token_type", enumToValue(token.type));
        root.addProperty("value", token.value);
        root.addProperty("id", token.getId());
        root.addProperty("assigned_label", gson.toJson(token.getAssignedValue()));
        root.addProperty("belongs_to", token.belongsTo() != null ? token.belongsTo.getId() : null);
        root.add("byte_pos", token.bytePos() != null ? serialize(token.bytePos()) : null);
        return root;
    }

    public JsonArray serialize(BytePosition pos) {
        var arr = new JsonArray();
        arr.add(pos.offset());
        arr.add(pos.length());
        return arr;
    }

    /* -----------------------------
    |           AST nodes           |
    ------------------------------ */

    @Override
    public JsonObject serialize(Node node) {
        if (node == null) {
            return null;
        }
        var json = switch (node) {
            // Operators
            case AddOp op -> serializeAddOp(op);
            case SubOp op -> serializeSubOp(op);
            case MulOp op -> serializeMulOp(op);
            case DivOp op -> serializeDivOp(op);
            case ModOp op -> serializeModOp(op);
            case MatMulOp op -> serializeMatMulOp(op);
            case FloorDivOp op -> serializeFloorDivOp(op);
            case EqOp op -> serializeEqOp(op);
            case GeOp op -> serializeGeOp(op);
            case GtOp op -> serializeGtOp(op);
            case LeOp op -> serializeLeOp(op);
            case LtOp op -> serializeLtOp(op);
            case UnaryMinusOp unaryMinusOp -> serializeUnaryMinusOp(unaryMinusOp);
            case UnaryPlusOp unaryPlusOp -> serializeUnaryPlusOp(unaryPlusOp);
            case InstanceOfOp op -> serializeInstanceOfOp(op);
            case NotEqOp op -> serializeNotEqOp(op);
            case ShortCircuitAndOp op -> serializeShortCircuitAndOp(op);
            case ShortCircuitOrOp op -> serializeShortCircuitOrOp(op);

            case LongCircuitAndOp op -> serializeLongCircuitAndOp(op);
            case LongCircuitOrOp op -> serializeLongCircuitOrOp(op);

            case PowOp op -> serializePowOp(op);
            case NotOp op -> serializeNotOp(op);
            case PostfixIncrementOp inc -> serializePostfixIncrementOp(inc);
            case PostfixDecrementOp dec -> serializePostfixDecrementOp(dec);
            case PrefixIncrementOp inc -> serializePrefixIncrementOp(inc);
            case PrefixDecrementOp dec -> serializePrefixDecrementOp(dec);
            case BitwiseAndOp bitwiseAndOp -> serializeBitwiseAndOp(bitwiseAndOp);
            case BitwiseOrOp bitwiseOrOp -> serializeBitwiseOrOp(bitwiseOrOp);
            case XorOp xorOp -> serializeXorOp(xorOp);
            case InversionOp inversionOp -> serializeInversionOp(inversionOp);
            case LeftShiftOp leftShiftOp -> serializeLeftShiftOp(leftShiftOp);
            case RightShiftOp rightShiftOp -> serializeRightShiftOp(rightShiftOp);
            case ContainsOp op -> serializeContainsOp(op);
            case ReferenceEqOp op -> serializeReferenceEqOp(op);
            case TernaryOperator ternaryOperator -> serializeTernaryOperator(ternaryOperator);

            // Literals
            case FloatLiteral l -> serializeFloatLiteral(l);
            case IntegerLiteral l -> serializeIntegerLiteral(l);
            case StringLiteral l -> serializeStringLiteral(l);
            case NullLiteral l -> serializeNullLiteral(l);
            case BoolLiteral l -> serializeBoolLiteral(l);
            case CharacterLiteral l -> serializeCharacterLiteral(l);

            case ArrayLiteral l -> serializeArrayLiteral(l);
            case ListLiteral l -> serializeListLiteral(l);
            case SetLiteral l -> serializeSetLiteral(l);
            case UnmodifiableListLiteral l -> serializeUnmodifiableListLiteral(l);
            case InterpolatedStringLiteral l -> serializeInterpolatedStringLiteral(l);
            case DictionaryLiteral l -> serializeDictionaryLiteral(l);

            case PointerMemberAccess memAcc -> serializePointerMemberAccess(memAcc);
            case PointerPackOp packOp -> serializePointerPackOp(packOp);
            case PointerUnpackOp unpackOp -> serializePointerUnpackOp(unpackOp);

            case ArrayInitializer arrInit -> serializeArrayInitializer(arrInit);
            case CastTypeExpression castType -> serializeCastTypeExpression(castType);
            case CommaExpression comma -> serializeCommaExpression(comma);
            case DeleteExpression del -> serializeDeleteExpression(del);
            case KeyValuePair kv -> serializeKeyValuePair(kv);
            case MemoryAllocationCall memAlloc -> serializeMemoryAllocationCall(memAlloc);
            case MemoryFreeCall memFreeAlloc -> serializeMemoryFreeCall(memFreeAlloc);
            case SizeofExpression sizeofExpr -> serializeSizeofExpression(sizeofExpr);
            case MemberAccess memberAccess -> serializeMemberAccess(memberAccess);
            case ExpressionSequence exprSeq -> serializeExpressionSequence(exprSeq);
            case ThreeWayComparisonOp threeWayComparisonOp -> serializeThreeWayComparisonOp(threeWayComparisonOp);
            case PlacementNewExpression plNew -> serializePlacementNewExpression(plNew);
            case ObjectNewExpression newExpr -> serializeObjectNewExpression(newExpr);
            case ArrayNewExpression newExpr -> serializeArrayNewExpression(newExpr);
            case StringFormat format -> serializeStringFormat(format);
            case QualifiedIdentifier ident -> serializeQualifiedIdentifier(ident);
            case ScopedIdentifier scopedIdentifier -> serializeScopedIdentifier(scopedIdentifier);
            case SelfReference selfRef -> serializeSelfReference(selfRef);
            case SuperClassReference superClassRef -> serializeSuperClassReference(superClassRef);
            case Alias alias -> serializeAlias(alias);
            case SimpleIdentifier expr -> serializeSimpleIdentifier(expr);
            case ContainerBasedComprehension compPh -> serializeContainerBasedComprehension(compPh);
            case RangeBasedComprehension compPh -> serializeRangeBasedComprehension(compPh);
            case StaticImportAll staticImportAll -> serializeStaticImportAll(staticImportAll);
            case StaticImportMembersFromModule staticImportMembersFromModule -> serializeStaticImportMembersFromModule(staticImportMembersFromModule);
            case ImportAllFromModule importAllFromModule -> serializeImportAllFromModule(importAllFromModule);
            case ImportMembersFromModule importMembersFromModule -> serializeImportMembersFromModule(importMembersFromModule);
            case ImportModule importModule -> serializeImportModule(importModule);
            case ImportModules importModules -> serializeImportModules(importModules);
            case Include include -> serializeInclude(include);
            case PackageDeclaration packageDeclaration -> serializePackageDeclaration(packageDeclaration);
            case ReturnStatement stmt -> serializeReturnStatement(stmt);
            case YieldStatement stmt -> serializeYieldStatement(stmt);
            case ChainedAssignmentStatement stmt -> serializeChainedAssignmentStatement(stmt);
            case MultipleAssignmentStatement stmt -> serializeMultipleAssignmentStatement(stmt);
            case ListUnpackingAssignmentStatement stmt -> serializeListUnpackingAssignmentStatement(stmt);
            case ListUnpackingVariableDeclaration stmt -> serializeListUnpackingVariableDeclaration(stmt);

            case BasicCaseBlock caseBlock -> serializeBasicCaseBlock(caseBlock);
            case DefaultCaseBlock defaultCaseBlock -> serializeDefaultCaseBlock(defaultCaseBlock);
            case FallthroughCaseBlock fallthroughCaseBlock -> serializeFallthroughCaseBlock(fallthroughCaseBlock);

            // Expressions
            case ParenthesizedExpression expr -> serializeParenthesizedExpression(expr);
            case AssignmentExpression expr -> serializeAssignmentExpression(expr);
            case CompoundComparison cmp -> serializeCompoundComparison(cmp);
            case DeleteStatement del -> serializeDeleteStatement(del);
            case FormatInput input -> serializeFormatInput(input);
            case FormatPrint print -> serializeFormatPrint(print);
            case PointerInputCommand command -> serializePointerInputCommand(command);
            case InputCommand command -> serializeInputCommand(command);
            case PrintValues printValues -> serializePrintValues(printValues);
            case ConstructorCall call -> serializeConstructorCall(call);
            case DestructorCall call -> serializeDestructorCall(call);
            case MethodCall call -> serializeMethodCall(call);
            case FunctionCall funcCall -> serializeFunctionCall(funcCall);
            case IndexExpression indexExpression -> serializeIndexExpression(indexExpression);
            case Range range -> serializeRange(range);

            case NumericType t -> serializeNumericType(t);
            case PointerType t -> serializePointerType(t);
            case ArrayType t -> serializeArrayType(t);
            case ReferenceType t -> serializeReferenceType(t);
            case StringType t -> serializeStringType(t);
            case Shape t -> serializeShape(t);
            case PlainCollectionType t -> serializePlainCollectionType(t);
            case DictionaryType t -> serializeDictType(t);
            case GenericInterface t -> serializeGenericUserType(t);
            case GenericUserType t -> serializeGenericUserType(t);
            case UserType t -> serializeUserType(t);
            case TypeAlternatives t -> serializeTypeAlternatives(t);
            case LiteralType t -> serializeLiteralType(t);
            case TupleType t -> serializeTupleType(t);
            case Type t -> serializeType(t);

            case InterfaceDefinition id -> serializeClassDefinition(id);
            case IteratorDefinition itd -> serializeIteratorDefinition(itd);
            case ClassDefinition cd -> serializeClassDefinition(cd);
            case ObjectConstructorDefinition ocd -> serializeObjectConstructorDefinition(ocd);
            case ObjectDestructorDefinition ocdef -> serializeObjectDestructorDefinition(ocdef);
            case MethodDefinition md -> serializeMethodDefinition(md);
            case GeneratorDefinition gd -> serializeFunctionDefinition(gd);
            case FunctionDefinition fd -> serializeFunctionDefinition(fd);
            case DefinitionArgument defArg -> serializeDefinitionArgument(defArg);
            case DeclarationArgument declarationArgument -> serializeDeclarationArgument(declarationArgument);
            case Annotation anno -> serializeAnnotation(anno);
            case PropertyAccessor accessor -> serializePropertyAccessor(accessor);
            case InheritanceSpecifier specifier -> serializeInheritanceSpecifier(specifier);
            case InterfaceDeclaration interfaceDeclaration -> serializeClassDeclaration(interfaceDeclaration);
            case ClassDeclaration classDeclaration -> serializeClassDeclaration(classDeclaration);
            case EnumDeclaration enumDeclaration -> serializeEnumDeclaration(enumDeclaration);
            case EnumConstantDeclaration enumConstantDeclaration -> serializeEnumConstantDeclaration(enumConstantDeclaration);
            case ObjectConstructorDeclaration objectConstructorDefinition -> serializeMethodDeclaration(objectConstructorDefinition);
            case ObjectDestructorDeclaration objectDestructorDefinition -> serializeMethodDeclaration(objectDestructorDefinition);
            case SeparatedVariableDeclaration separatedVariableDeclaration -> serializeSeparatedVariableDeclaration(separatedVariableDeclaration);
            case FieldDeclaration fieldDeclaration -> serializeVariableDeclaration(fieldDeclaration);
            case MethodDeclaration methodDeclaration -> serializeMethodDeclaration(methodDeclaration);
            case FunctionDeclaration functionDeclaration -> serializeFunctionDeclaration(functionDeclaration);

            // Statements
            case AssignmentStatement stmt -> serializeAssignmentStatement(stmt);
            case VariableDeclaration stmt -> serializeVariableDeclaration(stmt);
            case EmptyStatement stmt -> serializeEmptyStatement(stmt);
            case CompoundStatement stmt -> serializeCompoundStatement(stmt);
            case ExpressionStatement stmt -> serializeExpressionStatement(stmt);
            case IfStatement stmt -> serializeIfStatement(stmt);
            case ConditionBranch stmt -> serializeConditionBranch(stmt);
            case ExceptionCatchStatement stmt -> serializeExceptionCatchStatement(stmt);
            case CatchClause clause -> serializeCatchClause(clause);
            case ResourceContextStatement stmt -> serializeResourceContextStatement(stmt);
            case ScopeDeclarationStatement stmt -> serializeScopeDeclarationStatement(stmt);
            case RaiseExceptionStatement stmt -> serializeRaiseExceptionStatement(stmt);
            case InfiniteLoop infLoop -> serializeInfiniteLoop(infLoop);
            case GeneralForLoop stmt -> serializeGeneralForLoop(stmt);
            case RangeForLoop rangeLoop -> serializeRangeForLoop(rangeLoop);
            case ForEachLoop forEachLoop -> serializeForEachLoop(forEachLoop);
            case WhileLoop whileLoop -> serializeWhileLoop(whileLoop);
            case BreakStatement stmt -> serializeBreakStatement(stmt);
            case ContinueStatement stmt -> serializeContinueStatement(stmt);
            case SwitchStatement switchStatement -> serializeSwitchStatement(switchStatement);
            case DoWhileLoop doWhileLoop -> serializeDoWhileLoop(doWhileLoop);
            case GotoStatement stmt -> serializeGotoStatement(stmt);

            case ProgramEntryPoint entryPoint -> serializeProgramEntryPoint(entryPoint);
            case Comment comment -> serializeComment(comment);

            default -> throw new MeaningTreeSerializationException("Unexpected value: " + node);
        };

        json.addProperty("id", node.getId());
        json.addProperty("unique_hash", node.hashCode());
        var labels = node.getAllLabels();
        if (!labels.isEmpty()) {
            json.add("labels", serializeLabels(labels));
        }

        if (node.hasTrailingComments()) {
            JsonArray comments = new JsonArray();
            node.getTrailingComments().forEach(comment -> comments.add(serialize(comment)));
            json.add("trailing_comments", comments);
        }

        if (node instanceof Statement stmt && stmt.getJumpLabel() != null) {
            json.add("jump_label", serialize(stmt.getJumpLabel()));
        }

        if (node instanceof Import importNode) {
            importNode.getResolverMetadata()
                    .ifPresent(metadata -> json.add("resolver_metadata", serializeImportResolverMetadata(metadata)));
        }

        // Ссылка на выбранную перегрузку пишется здесь, а не в сериализаторе каждого вида
        // вызова: она одинакова для всех Callable и живёт на общем интерфейсе. Отсутствие поля
        // означает «вызов не разрешён» — законное состояние, а не потерянные данные.
        if (node instanceof Callable callable) {
            switch (callable.getResolution()) {
                case CallResolution.Resolved result -> json.addProperty("resolved_declaration_id", result.declaration().getId());
                case CallResolution.Unresolved.UNKNOWN -> { }
                case CallResolution.Unresolved result -> json.addProperty("resolution_issue", result.name());
            }
        }

        // Оценка значения выражения: пишется для любого выражения, а не только для узлов таблицы
        // областей, иначе десериализатор, который её читает, никогда бы её не получил
        return withNodeMetadata(node, json);
    }

    /**
     * Метаданные резолвинга пишутся здесь, а не в сериализаторах каждого вида импорта: они
     * одинаковы для всех и живут на общем предке.
     */
    @NotNull
    private JsonObject serializeImportResolverMetadata(@NotNull ImportResolverMetadata metadata) {
        JsonObject json = new JsonObject();
        json.addProperty("kind", enumToValue(metadata.kind()));
        if (metadata.resolvedFile().isPresent()) {
            json.addProperty("resolved_file", metadata.resolvedFile().get().toString());
        } else {
            json.add("resolved_file", JsonNull.INSTANCE);
        }
        return json;
    }

    /* -----------------------------
    |        Labels helpers        |
    ------------------------------ */
    private final Gson gson = new Gson();

    private JsonArray serializeLabels(Collection<Label> labels) {
        JsonArray array = new JsonArray();
        for (Label label : labels) {
            array.add(serializeLabel(label));
        }
        return array;
    }

    private JsonObject serializeLabel(Label label) {
        JsonObject json = new JsonObject();
        json.addProperty("id", label.getId());
        // Поле пишется только у невидимых меток: без него JSON остаётся таким же, как до
        // появления флага, и старые файлы читаются без изменений.
        if (label.isStealth()) {
            json.addProperty("stealth", true);
        }
        if (label.hasAttribute()) {
            Object attr = label.getAttribute();

            if (attr instanceof JsonElement je) {
                json.add("attr", je);
            } else if (attr instanceof Number n) {
                json.addProperty("attr", n);
            } else if (attr instanceof Boolean b) {
                json.addProperty("attr", b);
            } else if (attr instanceof String s) {
                json.addProperty("attr", s);
            } else if (attr instanceof Object[] arr) {
                JsonArray array = new JsonArray();
                for (Object o : arr) {
                    if (o instanceof Number n) {
                        array.add(n);
                    } else if (o instanceof Boolean b) {
                        array.add(b);
                    } else if (o instanceof String s) {
                        array.add(s);
                    }
                }
                json.add("attr", array);
            } else if (attr.getClass().isArray()) {
                // Массивы примитивов (int[], long[], double[], float[], boolean[]) —
                // такие атрибуты разрешены Label, ими размечаются, например, байтовые позиции
                JsonArray array = new JsonArray();
                int length = java.lang.reflect.Array.getLength(attr);
                for (int i = 0; i < length; i++) {
                    Object element = java.lang.reflect.Array.get(attr, i);
                    if (element instanceof Number n) {
                        array.add(n);
                    } else if (element instanceof Boolean b) {
                        array.add(b);
                    } else {
                        throw new MeaningTreeSerializationException(
                                "Unsupported array attribute element type: " + element.getClass()
                        );
                    }
                }
                json.add("attr", array);
            }  else {
                throw new MeaningTreeSerializationException(
                        "Unsupported attribute type: " + attr.getClass()
                );
            }
        } else {
            json.add("attr", JsonNull.INSTANCE);
        }
        return json;
    }

    /* -----------------------------
    |          Operators            |
    ------------------------------ */

    @NotNull
    private JsonObject serializeAddOp(@NotNull AddOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeSubOp(@NotNull SubOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeMulOp(@NotNull MulOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeDivOp(@NotNull DivOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeModOp(@NotNull ModOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeMatMulOp(@NotNull MatMulOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeFloorDivOp(@NotNull FloorDivOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializePowOp(@NotNull PowOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeEqOp(@NotNull EqOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeGeOp(@NotNull GeOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeGtOp(@NotNull GtOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeLeOp(@NotNull LeOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeLtOp(@NotNull LtOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeNotEqOp(@NotNull NotEqOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeReferenceEqOp(@NotNull ReferenceEqOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));
        json.addProperty("is_negative", op.isNegative());

        return json;
    }

    @NotNull
    private JsonObject serializeShortCircuitAndOp(@NotNull ShortCircuitAndOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeShortCircuitOrOp(@NotNull ShortCircuitOrOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeNotOp(@NotNull NotOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));

        return json;
    }

    @NotNull
    private JsonObject serializeUnaryMinusOp(@NotNull UnaryMinusOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));
        return json;
    }

    @NotNull
    private JsonObject serializeUnaryPlusOp(@NotNull UnaryPlusOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));

        return json;
    }

    @NotNull
    private JsonObject serializePostfixIncrementOp(@NotNull PostfixIncrementOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));

        return json;
    }

    @NotNull
    private JsonObject serializePostfixDecrementOp(@NotNull PostfixDecrementOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));

        return json;
    }

    @NotNull
    private JsonObject serializePrefixIncrementOp(@NotNull PrefixIncrementOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));

        return json;
    }

    @NotNull
    private JsonObject serializePrefixDecrementOp(@NotNull PrefixDecrementOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));

        return json;
    }

    @NotNull
    private JsonObject serializeBitwiseAndOp(@NotNull BitwiseAndOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeBitwiseOrOp(@NotNull BitwiseOrOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeXorOp(@NotNull XorOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeInversionOp(@NotNull InversionOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("operand", serialize(op.getArgument()));

        return json;
    }

    @NotNull
    private JsonObject serializeLeftShiftOp(@NotNull LeftShiftOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeRightShiftOp(@NotNull RightShiftOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeInstanceOfOp(@NotNull InstanceOfOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("expression", serialize(op.getLeft()));
        json.add("target_type", serialize(op.getRight()));

        return json;
    }

    @NotNull
    private JsonObject serializeContainsOp(@NotNull ContainsOp op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("element", serialize(op.getLeft()));
        json.add("collection", serialize(op.getRight()));
        json.addProperty("is_negative", op.isNegative());

        return json;
    }

    @NotNull
    private JsonObject serializeTernaryOperator(@NotNull TernaryOperator op) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("condition", serialize(op.getCondition()));
        json.add("true_expression", serialize(op.getThenExpr()));
        json.add("false_expression", serialize(op.getElseExpr()));

        return json;
    }

    /* -----------------------------
    |           Literals            |
    ------------------------------ */

    @NotNull
    private JsonObject serializeFloatLiteral(@NotNull FloatLiteral floatLiteral) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(floatLiteral));
        json.addProperty("value", floatLiteral.getValue());
        json.addProperty("is_double", floatLiteral.isDoublePrecision());

        return json;
    }

    @NotNull
    private JsonObject serializeIntegerLiteral(@NotNull IntegerLiteral integerLiteral) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(integerLiteral));
        json.addProperty("value", integerLiteral.getLongValue());
        json.addProperty("repr", integerLiteral.getIntegerRepresentation().toString());
        json.addProperty("is_long", integerLiteral.isLong());
        json.addProperty("is_unsigned", integerLiteral.isUnsigned());

        return json;
    }

    @NotNull
    private JsonObject serializeStringLiteral(@NotNull StringLiteral stringLiteral) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stringLiteral));
        json.addProperty("value", stringLiteral.getUnescapedValue());

        return json;
    }

    @NotNull
    private JsonObject serializeNullLiteral(@NotNull NullLiteral nullLiteral) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(nullLiteral));

        return json;
    }

    @NotNull
    private JsonObject serializeBoolLiteral(@NotNull BoolLiteral boolLiteral) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(boolLiteral));
        json.addProperty("value", boolLiteral.getValue());

        return json;
    }

    @NotNull
    private JsonObject serializeCharacterLiteral(@NotNull CharacterLiteral characterLiteral) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(characterLiteral));
        json.addProperty("value", characterLiteral.getValue());

        return json;
    }


    /* -----------------------------
    |         Expressions           |
    ------------------------------ */

    @NotNull
    private JsonObject serializeParenthesizedExpression(@NotNull ParenthesizedExpression expr) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("expression", serialize(expr.getExpression()));

        return json;
    }

    @NotNull
    private JsonObject serializeSimpleIdentifier(@NotNull SimpleIdentifier expr) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.addProperty("name", expr.getName());
        json.addProperty("repr_name", expr.internalRepresentation());

        return json;
    }

    @NotNull
    private JsonObject serializeAssignmentExpression(@NotNull AssignmentExpression expr) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("target", serialize(expr.getLValue()));
        json.add("value", serialize(expr.getRValue()));
        json.addProperty("augmented_operator", enumToValue(expr.getAugmentedOperator()));
        json.add("real_type", serialize(expr.getRealType()));

        return json;
    }

    @NotNull
    private JsonObject serializeCompoundComparison(@NotNull CompoundComparison cmp) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(cmp));

        JsonArray comparisons = new JsonArray();
        for (var comparison : cmp.getComparisons()) {
            JsonObject jsonComparison = new JsonObject();
            jsonComparison.add("left", serialize(comparison.getLeft()));
            jsonComparison.addProperty("operator", JsonNodeTypeClassMapper.getTypeForNode(comparison));
            jsonComparison.add("right", serialize(comparison.getRight()));
            comparisons.add(jsonComparison);
        }

        json.add("comparisons", comparisons);
        return json;
    }

    @NotNull
    private JsonObject serializeFunctionCall(@NotNull FunctionCall funcCall) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(funcCall));
        json.add("function", serialize(funcCall.getFunction()));

        JsonArray args = new JsonArray();
        for (var arg : funcCall.getArguments()) {
            args.add(serialize(arg));
        }

        json.add("arguments", args);
        return json;
    }

    @NotNull
    private JsonObject serializeIndexExpression(@NotNull IndexExpression indexExpression) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(indexExpression));
        json.add("expr", serialize(indexExpression.getExpression()));
        json.add("index", serialize(indexExpression.getIndex()));

        return json;
    }


    /* -----------------------------
    |          Statements           |
    ------------------------------ */

    @NotNull
    private JsonObject serializeAssignmentStatement(@NotNull AssignmentStatement stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("target", serialize(stmt.getLValue()));
        json.add("value", serialize(stmt.getRValue()));
        json.addProperty("augmented_operator", enumToValue(stmt.getAugmentedOperator()));
        json.add("real_type", serialize(stmt.getRealType()));

        return json;
    }

    @NotNull
    private JsonObject serializeEmptyStatement(@NotNull EmptyStatement stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));

        return json;
    }

    @NotNull
    private JsonObject serializeVariableDeclaration(@NotNull VariableDeclaration stmt) {
        JsonObject json = new JsonObject();

        if (stmt instanceof FieldDeclaration decl) {
            json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
            JsonArray modifiers = new JsonArray();
            for (var t : decl.getModifiers()) modifiers.add(enumToValue(t));
            json.add("modifiers", modifiers);
        } else {
            json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        }

        JsonArray declarators = new JsonArray();
        for (VariableDeclarator varDecl : stmt.getDeclarators()) {
            JsonObject jsonDeclaration = new JsonObject();
            jsonDeclaration.addProperty("id", varDecl.getId());
            jsonDeclaration.addProperty("type", "variable_declarator");
            jsonDeclaration.add("identifier", serialize(varDecl.getIdentifier()));
            if (varDecl.getRValue() != null) {
                jsonDeclaration.add("rvalue", serialize(varDecl.getRValue()));
            }
            jsonDeclaration.add("real_type", serialize(varDecl.getRealType()));
            varDecl.getEffectivelyConstant().ifPresent(
                    constant -> jsonDeclaration.addProperty("is_effectively_constant", constant));
            declarators.add(jsonDeclaration);
        }

        json.add("declarators", declarators);
        json.add("var_type", serialize(stmt.getType()));
        JsonArray anno = new JsonArray();
        for (var t : stmt.getAnnotations()) anno.add(serialize(t));
        json.add("annotations", anno);
        return json;
    }

    @NotNull
    private JsonObject serializeCompoundStatement(@NotNull CompoundStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        stmt.getScopeId().ifPresent(scopeId -> json.addProperty("scope_id", scopeId));

        JsonArray statements = new JsonArray();
        for (var statement : stmt.getNodes()) {
            statements.add(serialize(statement));
        }

        json.add("statements", statements);
        return json;
    }

    @NotNull
    private JsonObject serializeExpressionStatement(@NotNull ExpressionStatement stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("expression", serialize(stmt.getExpression()));

        return json;
    }

    @NotNull
    private JsonObject serializeIfStatement(@NotNull IfStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));

        JsonArray branches = new JsonArray();
        for (var branch : stmt.getBranches()) {
            branches.add(serialize(branch));
        }

        json.add("branches", branches);
        if (stmt.hasElseBranch()) {
            json.add("elseBranch", serialize(stmt.getElseBranch()));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeConditionBranch(@NotNull ConditionBranch branch) {
        JsonObject branchJson = new JsonObject();

        if (branch.getCondition() != null) {
            branchJson.add("condition", serialize(branch.getCondition()));
        }

        branchJson.add("body", serialize(branch.getBody()));
        branchJson.addProperty("id", branch.getId());
        branchJson.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(branch));

        return branchJson;
    }


    @NotNull
    private JsonObject serializeExceptionCatchStatement(@NotNull ExceptionCatchStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));

        json.add("body", serialize(stmt.getBody()));
        json.add("resources", serializeResources(stmt.getResourceDeclarations()));

        JsonArray clauses = new JsonArray();
        for (var clause : stmt.getCatchClauses()) {
            clauses.add(serialize(clause));
        }
        json.add("catch_clauses", clauses);

        if (stmt.hasElseBranch()) {
            json.add("elseBranch", serialize(stmt.getElseBranch()));
        }
        if (stmt.hasFinallyBranch()) {
            json.add("finallyBranch", serialize(stmt.getFinallyBranch()));
        }

        return json;
    }

    @NotNull
    private JsonObject serializeScopeDeclarationStatement(@NotNull ScopeDeclarationStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.addProperty("kind", stmt.getKind().name());

        JsonArray names = new JsonArray();
        for (SimpleIdentifier name : stmt.getNames()) {
            names.add(serialize(name));
        }
        json.add("names", names);

        return json;
    }

    @NotNull
    private JsonObject serializeResourceContextStatement(@NotNull ResourceContextStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));

        json.add("resources", serializeResources(stmt.getResourceDeclarations()));
        json.add("body", serialize(stmt.getBody()));

        return json;
    }

    @NotNull
    private JsonArray serializeResources(@NotNull List<Node> resources) {
        JsonArray json = new JsonArray();
        for (Node resource : resources) {
            json.add(serialize(resource));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeCatchClause(@NotNull CatchClause clause) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(clause));

        JsonArray exceptionTypes = new JsonArray();
        for (var exceptionType : clause.getExceptionTypes()) {
            exceptionTypes.add(serialize(exceptionType));
        }
        json.add("exception_types", exceptionTypes);

        if (clause.hasName()) {
            json.add("name", serialize(clause.getName()));
        }
        json.add("body", serialize(clause.getBody()));

        return json;
    }

    @NotNull
    private JsonObject serializeRaiseExceptionStatement(@NotNull RaiseExceptionStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));

        if (stmt.hasException()) {
            json.add("exception", serialize(stmt.getException()));
        }

        return json;
    }

    @NotNull
    private JsonObject serializeGeneralForLoop(@NotNull GeneralForLoop stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));

        if (stmt.hasInitializer()) {
            json.add("initializer", serialize(stmt.getInitializer()));
        }

        if (stmt.hasCondition()) {
            json.add("condition", serialize(stmt.getCondition()));
        }

        if (stmt.hasUpdate()) {
            json.add("update", serialize(stmt.getUpdate()));
        }

        json.add("body", serialize(stmt.getBody()));
        if (stmt.hasElseBranch()) {
            json.add("elseBranch", serialize(stmt.getElseBranch()));
        }
        json.addProperty("id", stmt.getId());
        return withLoopMetadata(stmt, json);
    }

    @NotNull
    private JsonObject serializeRange(@NotNull Range range) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(range));
        json.add("start", serialize(range.getStart()));
        json.add("stop", serialize(range.getStop()));
        json.add("step", serialize(range.getStep()));

        json.addProperty("isExcludingStart", range.isExcludingStart());
        json.addProperty("isExcludingEnd", range.isExcludingEnd());
        json.addProperty("direction", enumToValue(range.getDirection()));
        range.getIterationEstimate().ifPresent(estimate -> json.add("iteration_estimate", serializeLoopIterationEstimate(estimate)));

        json.addProperty("id", range.getId());
        return json;
    }

    @NotNull
    private JsonObject serializeRangeForLoop(@NotNull RangeForLoop stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("identifier", serialize(stmt.getIdentifier()));
        json.add("range", serialize(stmt.getRange()));
        json.add("body", serialize(stmt.getBody()));
        if (stmt.hasElseBranch()) {
            json.add("elseBranch", serialize(stmt.getElseBranch()));
        }

        json.addProperty("id", stmt.getId());
        return withLoopMetadata(stmt, json);
    }

    @NotNull
    private JsonObject serializeForEachLoop(@NotNull ForEachLoop stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("item", serialize(stmt.getItem()));
        json.add("container", serialize(stmt.getExpression()));
        json.add("body", serialize(stmt.getBody()));
        if (stmt.hasElseBranch()) {
            json.add("elseBranch", serialize(stmt.getElseBranch()));
        }

        return withLoopMetadata(stmt, json);
    }

    @NotNull
    private JsonObject serializeWhileLoop(@NotNull WhileLoop stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("condition", serialize(stmt.getCondition()));
        json.add("body", serialize(stmt.getBody()));
        if (stmt.hasElseBranch()) {
            json.add("elseBranch", serialize(stmt.getElseBranch()));
        }

        json.addProperty("id", stmt.getId());
        return withLoopMetadata(stmt, json);
    }

    @NotNull
    private JsonObject serializeBreakStatement(@NotNull BreakStatement stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        if (stmt.getJumpDestination() != null) {
            json.add("jump_destination", serialize(stmt.getJumpDestination()));
        }

        return json;
    }

    @NotNull
    private JsonObject serializeListUnpackingVariableDeclaration(@NotNull ListUnpackingVariableDeclaration stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        JsonArray identifiers = new JsonArray();
        for (var name : stmt.getVariableNames()) {
            identifiers.add(serialize(name));
        }
        json.add("variable_names", identifiers);
        json.add("value", serialize(stmt.getValue()));

        return json;
    }

    @NotNull
    private JsonObject serializeListUnpackingAssignmentStatement(@NotNull ListUnpackingAssignmentStatement stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        JsonArray identifiers = new JsonArray();
        for (var name : stmt.getVariableNames()) {
            identifiers.add(serialize(name));
        }
        json.add("variable_names", identifiers);
        json.add("value", serialize(stmt.getValue()));

        return json;
    }

    @NotNull
    private JsonObject serializeGotoStatement(@NotNull GotoStatement stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("jump_destination", serialize(stmt.getJumpDestination()));

        return json;
    }

    @NotNull
    private JsonObject serializeContinueStatement(@NotNull ContinueStatement stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        if (stmt.getJumpDestination() != null) {
            json.add("jump_destination", serialize(stmt.getJumpDestination()));
        }

        return json;
    }

    @NotNull
    private JsonObject serializeSwitchStatement(@NotNull SwitchStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("expression", serialize(stmt.getTargetExpression()));

        JsonArray cases = new JsonArray();
        for (var switchCase : stmt.getCases()) {
            cases.add(serialize(switchCase));
        }

        if (stmt.hasDefaultCase()) {
            json.add("default", serialize(Objects.requireNonNull(stmt.getDefaultCase())));
        }

        json.add("cases", cases);
        return json;
    }

    @NotNull
    private JsonObject serializeDoWhileLoop(@NotNull DoWhileLoop stmt) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        json.add("body", serialize(stmt.getBody()));
        json.add("condition", serialize(stmt.getCondition()));
        if (stmt.hasElseBranch()) {
            json.add("elseBranch", serialize(stmt.getElseBranch()));
        }

        json.addProperty("id", stmt.getId());
        return withLoopMetadata(stmt, json);
    }


    /* -----------------------------
    |            Other              |
    ------------------------------ */

    @NotNull
    private JsonObject serializeProgramEntryPoint(@NotNull ProgramEntryPoint entryPoint) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(entryPoint));

        JsonArray body = new JsonArray();
        for (var entry : entryPoint.getBody()) {
            body.add(serialize(entry));
        }

        json.add("body", body);
        json.addProperty("id", entryPoint.getId());
        if (entryPoint.hasMainClass()) {
            json.addProperty("main_class_id", entryPoint.getMainClass().getId());
            if (!isInBody(entryPoint, entryPoint.getMainClass())) {
                addNodeReference(json, "main_class_ref", entryPoint.getMainClass());
            }
        }
        if (entryPoint.hasEntryPoint()) {
            json.addProperty("entry_point_node_id", entryPoint.getEntryPoint().getId());
            if (!isInBody(entryPoint, entryPoint.getEntryPoint())) {
                addNodeReference(json, "entry_point_node_ref", entryPoint.getEntryPoint());
            }
        }
        return json;
    }

    /**
     * Добавляет неструктурную ссылку как полный узел и проверяет соглашение об имени поля.
     */
    private void addNodeReference(@NotNull JsonObject json, @NotNull String field, Node reference) {
        if (!field.endsWith("_ref")) {
            throw new MeaningTreeSerializationException(
                    "Embedded node reference field must end with _ref: " + field
            );
        }
        json.add(field, serialize(reference));
    }

    /**
     * Входит ли узел в тело точки входа. Главный класс и узел точки входа могут лежать
     * вне {@code body}, и тогда ссылки по id некуда разрешать при десериализации.
     */
    private boolean isInBody(@NotNull ProgramEntryPoint entryPoint, @NotNull Node target) {
        for (Node node : entryPoint.getBody()) {
            if (node == target) {
                return true;
            }
            for (var info : node) {
                if (info.node() == target) {
                    return true;
                }
            }
        }
        return false;
    }

    @NotNull
    private JsonObject serializeComment(@NotNull Comment comment) {
        JsonObject json = new JsonObject();

        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(comment));
        json.addProperty("content", comment.getUnescapedContent());
        json.addProperty("style", enumToValue(comment.getStyle()));

        return json;
    }

    @NotNull
    private JsonObject serializeLongCircuitAndOp(@NotNull LongCircuitAndOp op) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));
        return json;
    }

    @NotNull
    private JsonObject serializeLongCircuitOrOp(@NotNull LongCircuitOrOp op) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(op));
        json.add("left_operand", serialize(op.getLeft()));
        json.add("right_operand", serialize(op.getRight()));
        return json;
    }

    @NotNull
    private JsonObject serializeArrayLiteral(@NotNull ArrayLiteral l) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(l));
        JsonArray elements = new JsonArray();
        for (var el : l.getList()) elements.add(serialize(el));
        json.add("elements", elements);
        if (l.getTypeHint() != null) {
            json.add("type_hint", serialize(l.getTypeHint()));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeListLiteral(@NotNull ListLiteral l) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(l));
        JsonArray elements = new JsonArray();
        for (var el : l.getList()) elements.add(serialize(el));
        json.add("elements", elements);
        if (l.getTypeHint() != null) {
            json.add("type_hint", serialize(l.getTypeHint()));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeSetLiteral(@NotNull SetLiteral l) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(l));
        JsonArray elements = new JsonArray();
        for (var el : l.getList()) elements.add(serialize(el));
        json.add("elements", elements);
        if (l.getTypeHint() != null) {
            json.add("type_hint", serialize(l.getTypeHint()));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeUnmodifiableListLiteral(@NotNull UnmodifiableListLiteral l) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(l));
        JsonArray elements = new JsonArray();
        for (var el : l.getList()) elements.add(serialize(el));
        json.add("elements", elements);
        if (l.getTypeHint() != null) {
            json.add("type_hint", serialize(l.getTypeHint()));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeInterpolatedStringLiteral(@NotNull InterpolatedStringLiteral l) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(l));
        JsonArray parts = new JsonArray();
        for (var part : l.components()) parts.add(serialize(part));
        json.add("components", parts);
        json.addProperty("type", enumToValue(l.getStringType()));
        return json;
    }

    @NotNull
    private JsonObject serializePointerMemberAccess(@NotNull PointerMemberAccess expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("expression", serialize(expr.getExpression()));
        json.add("member", serialize(expr.getMember()));
        return json;
    }

    @NotNull
    private JsonObject serializePointerPackOp(@NotNull PointerPackOp expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("operand", serialize(expr.getArgument()));
        return json;
    }

    @NotNull
    private JsonObject serializePointerUnpackOp(@NotNull PointerUnpackOp expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("operand", serialize(expr.getArgument()));
        return json;
    }

    @NotNull
    private JsonObject serializeConstructorCall(@NotNull ConstructorCall call) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(call));
        json.add("owner", serialize(call.getOwner()));
        json.addProperty("base_class_call", call.isBaseClassCall());
        JsonArray args = new JsonArray();
        for (var arg : call.getArguments()) args.add(serialize(arg));
        json.add("arguments", args);
        return json;
    }

    @NotNull
    private JsonObject serializeDestructorCall(@NotNull DestructorCall call) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(call));
        json.add("owner", serialize(call.getOwner()));
        return json;
    }

    @NotNull
    private JsonObject serializeMethodCall(@NotNull MethodCall call) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(call));
        json.add("receiver", serialize(call.getObject()));
        json.add("method_name", serialize(call.getFunction()));
        if (call.getQualifier() != null) json.add("qualifier", serialize(call.getQualifier()));
        JsonArray args = new JsonArray();
        for (var arg : call.getArguments()) args.add(serialize(arg));
        json.add("arguments", args);
        return json;
    }

    @NotNull
    private JsonObject serializeReturnStatement(@NotNull ReturnStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        if (stmt.getExpression() != null) {
            json.add("expression", serialize(stmt.getExpression()));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeYieldStatement(@NotNull YieldStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        if (stmt.getValue() != null) {
            json.add("value", serialize(stmt.getValue()));
        }
        json.addProperty("delegated", stmt.isDelegated());
        return json;
    }

    @NotNull
    private JsonObject serializeChainedAssignmentStatement(@NotNull ChainedAssignmentStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        JsonArray targets = new JsonArray();
        for (var target : stmt.getTargets()) targets.add(serialize(target));
        json.add("targets", targets);
        json.add("value", serialize(stmt.getValue()));
        JsonArray declarations = new JsonArray();
        for (var declaration : stmt.getVariableDeclarations()) declarations.add(serialize(declaration));
        json.add("variable_declarations", declarations);
        json.add("real_type", serialize(stmt.getRealType()));
        return json;
    }

    @NotNull
    private JsonObject serializeMultipleAssignmentStatement(@NotNull MultipleAssignmentStatement stmt) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(stmt));
        JsonArray targets = new JsonArray();
        for (var t : stmt.getStatements()) targets.add(serialize(t));
        json.add("targets", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeBasicCaseBlock(@NotNull BasicCaseBlock block) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(block));
        json.add("body", serialize(block.getBody()));
        addMatchValues(json, block);
        return json;
    }

    @NotNull
    private JsonObject serializeDefaultCaseBlock(@NotNull DefaultCaseBlock block) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(block));
        json.add("body", serialize(block.getBody()));
        return json;
    }

    @NotNull
    private JsonObject serializeFallthroughCaseBlock(@NotNull FallthroughCaseBlock block) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(block));
        addMatchValues(json, block);
        json.add("body", serialize(block.getBody()));
        return json;
    }

    /**
     * Единственное значение ветки пишется прежним полем {@code match_value}, чтобы не менять
     * формат обычных веток; несколько значений — списком {@code match_values}.
     */
    private void addMatchValues(@NotNull JsonObject json, @NotNull MatchValueCaseBlock block) {
        List<Expression> values = block.getMatchValues();
        if (values.size() == 1) {
            json.add("match_value", serialize(values.getFirst()));
            return;
        }
        JsonArray array = new JsonArray();
        for (Expression value : values) array.add(serialize(value));
        json.add("match_values", array);
    }

    @NotNull
    private JsonObject serializeArrayInitializer(@NotNull ArrayInitializer expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        JsonArray targets = new JsonArray();
        for (var t : expr.getValues()) targets.add(serialize(t));
        json.add("elements", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeCastTypeExpression(@NotNull CastTypeExpression expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("target_type", serialize(expr.getCastType()));
        json.add("value", serialize(expr.getValue()));
        return json;
    }

    @NotNull
    private JsonObject serializeCommaExpression(@NotNull CommaExpression expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        JsonArray targets = new JsonArray();
        for (var t : expr.getExpressions()) targets.add(serialize(t));
        json.add("expressions", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeDeleteExpression(@NotNull DeleteExpression expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("expr", serialize(expr.getTarget()));
        return json;
    }

    @NotNull
    private JsonObject serializeDeleteStatement(@NotNull DeleteStatement expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("expr", serialize(expr.getTarget()));
        return json;
    }

    @NotNull
    private JsonObject serializeKeyValuePair(@NotNull KeyValuePair expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("key", serialize(expr.key()));
        json.add("value", serialize(expr.value()));
        return json;
    }

    @NotNull
    private JsonObject serializeMemoryAllocationCall(@NotNull MemoryAllocationCall expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.addProperty("is_clear", expr.isClearAllocation());
        json.add("function", serialize(expr.getFunction()));

        JsonArray args = new JsonArray();
        for (var arg : expr.getArguments()) {
            args.add(serialize(arg));
        }

        json.add("arguments", args);
        return json;
    }

    @NotNull
    private JsonObject serializeMemoryFreeCall(@NotNull MemoryFreeCall expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("value", serialize(expr.getArguments().getFirst()));
        return json;
    }

    @NotNull
    private JsonObject serializeSizeofExpression(@NotNull SizeofExpression expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("value", serialize(expr.getExpression()));
        return json;
    }

    @NotNull
    private JsonObject serializeMemberAccess(@NotNull MemberAccess expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("expression", serialize(expr.getExpression()));
        json.add("member", serialize(expr.getMember()));
        return json;
    }

    @NotNull
    private JsonObject serializeExpressionSequence(@NotNull ExpressionSequence expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        JsonArray targets = new JsonArray();
        for (var t : expr.getExpressions()) targets.add(serialize(t));
        json.add("expressions", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeThreeWayComparisonOp(@NotNull ThreeWayComparisonOp expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("left_operand", serialize(expr.getLeft()));
        json.add("right_operand", serialize(expr.getRight()));
        return json;
    }

    @NotNull
    private JsonObject serializePlacementNewExpression(@NotNull PlacementNewExpression expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("target_type", serialize(expr.getType()));
        JsonArray targets = new JsonArray();
        for (var t : expr.getConstructorArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        json.addProperty("is_stack_allocated", expr.isStackAllocated());
        return json;
    }

    @NotNull
    private JsonObject serializeArrayNewExpression(@NotNull ArrayNewExpression expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("target_type", serialize(expr.getType()));
        json.add("shape", serialize(expr.getShape()));
        json.add("initializer", expr.getInitializer() != null ? serialize(expr.getInitializer()) : null);
        json.addProperty("is_stack_allocated", expr.isStackAllocated());
        return json;
    }

    private JsonObject serializeStringFormat(@NotNull StringFormat expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("template", serialize(expr.getTemplate()));
        JsonArray substitutions = new JsonArray();
        for (var substitution : expr.getSubstitutions()) substitutions.add(serialize(substitution));
        json.add("substitutions", substitutions);
        return json;
    }

    private JsonObject serializeDictionaryLiteral(@NotNull DictionaryLiteral literal) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(literal));
        JsonArray entries = new JsonArray();
        for (var entry : literal.getDictionary().entrySet()) {
            JsonObject pair = new JsonObject();
            pair.add("key", serialize(entry.getKey()));
            pair.add("value", serialize(entry.getValue()));
            entries.add(pair);
        }
        json.add("entries", entries);
        if (literal.getKeyTypeHint() != null) {
            json.add("key_type_hint", serialize(literal.getKeyTypeHint()));
        }
        if (literal.getValueTypeHint() != null) {
            json.add("value_type_hint", serialize(literal.getValueTypeHint()));
        }
        return json;
    }

    private JsonObject serializeInclude(@NotNull Include include) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(include));
        json.add("file_name", serialize(include.getFileName()));
        json.addProperty("include_type", enumToValue(include.getIncludeType()));
        return json;
    }

    private JsonObject serializeObjectNewExpression(@NotNull ObjectNewExpression expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("target_type", serialize(expr.getType()));
        JsonArray targets = new JsonArray();
        for (var t : expr.getConstructorArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        json.addProperty("is_stack_allocated", expr.isStackAllocated());
        return json;
    }

    @NotNull
    private JsonObject serializeQualifiedIdentifier(@NotNull QualifiedIdentifier expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("scope", serialize(expr.getScope()));
        json.add("member", serialize(expr.getMember()));
        json.addProperty("repr_name", expr.internalRepresentation());
        return json;
    }

    @NotNull
    private JsonObject serializeScopedIdentifier(@NotNull ScopedIdentifier expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        JsonArray targets = new JsonArray();
        for (var t : expr.getScopeResolution()) targets.add(serialize(t));
        json.add("identifiers", targets);
        json.addProperty("repr_name", expr.internalRepresentation());
        return json;
    }

    @NotNull
    private JsonObject serializeSelfReference(@NotNull SelfReference expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.addProperty("name", expr.getName());
        return json;
    }

    @NotNull
    private JsonObject serializeSuperClassReference(@NotNull SuperClassReference expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.addProperty("name", expr.getName());
        return json;
    }

    @NotNull
    private JsonObject serializeAlias(@NotNull Alias expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("realName", serialize(expr.getRealName()));
        json.add("alias", serialize(expr.getAlias()));
        return json;
    }

    @NotNull
    private JsonObject serializeComprehensionItem(@NotNull Comprehension.ComprehensionItem expr) {
        if (expr instanceof KeyValuePair) return serialize((KeyValuePair) expr);

        JsonObject json = new JsonObject();
        json.addProperty("type", "%s_comprehension_item".formatted(switch (expr.getClass().getName()) {
            case "SetItem"-> "set";
            default -> "list";
        }));
        if (expr instanceof Comprehension.ListItem item) {
            json.add("expression", serialize(item.value()));
        } else if (expr instanceof Comprehension.SetItem item) {
            json.add("expression", serialize(item.value()));
        }

        return json;
    }


    @NotNull
    private JsonObject serializeContainerBasedComprehension(@NotNull ContainerBasedComprehension expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("condition", expr.hasCondition() ? serialize(expr.getCondition()) : null);
        json.add("container_item", serialize(expr.getContainerItemDeclaration()));
        json.add("container", serialize(expr.getContainerExpression()));
        json.add("item", serializeComprehensionItem(expr.getItem()));
        return json;
    }


    @NotNull
    private JsonObject serializeRangeBasedComprehension(@NotNull RangeBasedComprehension expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("condition", expr.hasCondition() ? serialize(expr.getCondition()) : null);
        json.add("item", serializeComprehensionItem(expr.getItem()));
        json.add("range", serialize(expr.getRange()));
        json.add("identifier", serialize(expr.getRangeVariableIdentifier()));
        return json;
    }

    @NotNull
    private JsonObject serializeFormatInput(@NotNull FormatInput expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("format_string", serialize(expr.getFormatString()));
        JsonArray targets = new JsonArray();
        for (var t : expr.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeFormatPrint(@NotNull FormatPrint expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("format_string", serialize(expr.getFormatString()));
        json.add("separator", serialize(expr.separator));
        json.add("end", serialize(expr.end));
        JsonArray targets = new JsonArray();
        for (var t : expr.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        return json;
    }

    @NotNull
    private JsonObject serializePointerInputCommand(@NotNull PointerInputCommand expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        JsonArray targets = new JsonArray();
        for (var t : expr.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        json.add("target", serialize(expr.getTargetString()));
        return json;
    }

    @NotNull
    private JsonObject serializeInputCommand(@NotNull InputCommand expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        JsonArray targets = new JsonArray();
        for (var t : expr.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        return json;
    }

    @NotNull
    private JsonObject serializePrintValues(@NotNull PrintValues expr) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(expr));
        json.add("separator", serialize(expr.separator));
        json.add("end", serialize(expr.end));
        JsonArray targets = new JsonArray();
        for (var t : expr.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        return json;
    }

    /* -----------------------------
    |             Types             |
    ------------------------------ */

    private JsonObject serializeType(@NotNull Type t) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(t));
        json.addProperty("is_const", t.isConst());
        json.addProperty("is_forward_reference", t.isForwardReference());
        json.addProperty("is_boxed", t.isBoxed());
        json.addProperty("is_nullable", t.isNullable());
        return json;
    }

    @NotNull
    private JsonObject serializeNumericType(@NotNull NumericType t) {
        JsonObject json = serializeType(t);
        json.addProperty("size", t.size);
        if (t instanceof IntType intt) {
            json.addProperty("unsigned", intt.isUnsigned);
        }
        return json;
    }

    @NotNull
    private JsonObject serializePointerType(@NotNull PointerType t) {
        JsonObject json = serializeType(t);
        json.add("target_type", serialize(t.getTargetType()));
        return json;
    }

    @NotNull
    private JsonObject serializeReferenceType(@NotNull ReferenceType t) {
        JsonObject json = serializeType(t);
        json.add("target_type", serialize(t.getTargetType()));
        return json;
    }

    @NotNull
    private JsonObject serializeStringType(@NotNull StringType t) {
        JsonObject json = serializeType(t);
        json.addProperty("char_size", t.getCharSize());
        json.addProperty("c_style", t.isCStyleString());
        json.addProperty("immutable", t.isImmutable());
        if (t.getMaxLength() != null) {
            json.add("max_length", serialize(t.getMaxLength()));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeArrayType(@NotNull ArrayType t) {
        JsonObject json = serializeType(t);
        json.add("target_type", serialize(t.getItemType()));
        json.add("shape", serialize(t.getShape()));
        return json;
    }

    @NotNull
    private JsonObject serializePlainCollectionType(@NotNull PlainCollectionType t) {
        JsonObject json = serializeType(t);
        json.add("target_type", serialize(t.getItemType()));
        return json;
    }

    @NotNull
    private JsonObject serializeDictType(@NotNull DictionaryType t) {
        JsonObject json = serializeType(t);
        json.add("key_type", serialize(t.getKeyType()));
        json.add("value_type", serialize(t.getValueType()));
        return json;
    }

    @NotNull
    private JsonObject serializeShape(@NotNull Shape t) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(t));
        json.addProperty("dimension_count", t.getDimensionCount());
        JsonArray targets = new JsonArray();
        for (var v : t.getDimensions()) targets.add(serialize(v));
        json.add("dimensions", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeGenericUserType(@NotNull GenericUserType t) {
        JsonObject json = serializeType(t);
        json.add("name", serialize(t.getQualifiedName()));
        JsonArray targets = new JsonArray();
        for (var v : t.getTypeParameters()) targets.add(serialize(v));
        json.add("templates", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeUserType(@NotNull UserType t) {
        JsonObject json = serializeType(t);
        json.add("name", serialize(t.getQualifiedName()));
        return json;
    }

    @NotNull
    private JsonObject serializeLiteralType(@NotNull LiteralType t) {
        JsonObject json = serializeType(t);
        json.add("literal", serialize(t.getLiteral()));
        return json;
    }

    @NotNull
    private JsonObject serializeTypeAlternatives(@NotNull TypeAlternatives t) {
        JsonObject json = serializeType(t);
        JsonArray altList = new JsonArray();
        for (var alt : t.get()) altList.add(serialize(alt));
        json.add("alternatives", altList);
        return json;
    }

    @NotNull
    private JsonObject serializeTupleType(@NotNull TupleType t) {
        JsonObject json = serializeType(t);
        JsonArray items = new JsonArray();
        for (var i : t.getTupleElementTypes()) items.add(serialize(i));
        json.add("elements", items);
        return json;
    }

    /* -----------------------------
    |   Definitions and declarations |
    ------------------------------ */

    @NotNull
    private JsonObject serializeClassDefinition(@NotNull ClassDefinition def) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(def));
        json.add("declaration", serialize(def.getDeclaration()));
        json.add("body", serialize(def.getBody()));
        return json;
    }

    @NotNull
    private JsonObject serializeIteratorDefinition(@NotNull IteratorDefinition def) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(def));
        json.add("declaration", serialize(def.getDeclaration()));
        json.add("body", serialize(def.getBody()));
        json.add("element_type", serialize(def.getElementType()));
        json.add("has_next_method", serialize(def.getHasNextMethod()));
        json.add("next_method", serialize(def.getNextMethod()));
        return json;
    }

    @NotNull
    private JsonObject serializeObjectConstructorDefinition(@NotNull ObjectConstructorDefinition def) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(def));
        json.add("declaration", serialize(def.getDeclaration()));
        json.add("body", serialize(def.getBody()));
        return json;
    }

    @NotNull
    private JsonObject serializeObjectDestructorDefinition(@NotNull ObjectDestructorDefinition def) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(def));
        json.add("declaration", serialize(def.getDeclaration()));
        json.add("body", serialize(def.getBody()));
        return json;
    }

    @NotNull
    private JsonObject serializeMethodDefinition(@NotNull MethodDefinition def) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(def));
        json.add("declaration", serialize(def.getDeclaration()));
        json.add("body", serialize(def.getBody()));
        return json;
    }

    @NotNull
    private JsonObject serializeFunctionDefinition(@NotNull FunctionDefinition def) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(def));
        json.add("declaration", serialize(def.getDeclaration()));
        json.add("body", serialize(def.getBody()));
        return json;
    }

    @NotNull
    private JsonObject serializeDefinitionArgument(@NotNull DefinitionArgument arg) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(arg));
        json.addProperty("name", arg.hasVisibleName() ? arg.getName().getName() : null);
        json.addProperty("name_id", arg.hasVisibleName() ? arg.getName().getId() : null);
        json.add("initial", serialize(arg.getInitialExpression()));
        json.addProperty("is_dict_unpacking", arg.isDictUnpacking());
        json.addProperty("is_list_unpacking", arg.isListUnpacking());
        return json;
    }

    @NotNull
    private JsonObject serializeDeclarationArgument(@NotNull DeclarationArgument arg) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(arg));
        json.add("target_type", serialize(arg.getElementType()));
        json.add("initial", serialize(arg.getInitialExpression()));
        json.addProperty("is_dict_unpacking", arg.isDictUnpacking());
        json.addProperty("is_list_unpacking", arg.isListUnpacking());
        json.addProperty("name", arg.getName() == null ? null : arg.getName().getName());
        json.addProperty("name_id", arg.getName() == null ? null : arg.getName().getId());
        JsonArray anno = new JsonArray();
        for (var t : arg.getAnnotations()) anno.add(serialize(t));
        json.add("annotations", anno);
        return json;
    }

    @NotNull
    private JsonObject serializeAnnotation(@NotNull Annotation anno) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(anno));
        json.add("function", serialize(anno.getFunctionExpression()));
        JsonArray targets = new JsonArray();
        for (var t : anno.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeClassDeclaration(@NotNull ClassDeclaration decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        JsonArray targets = new JsonArray();
        for (var t : decl.getModifiers()) targets.add(enumToValue(t));
        json.add("modifiers", targets);
        json.add("name", serialize(decl.getName()));
        JsonArray parTypes = new JsonArray();
        for (InheritanceSpecifier specifier : decl.getInheritanceSpecifiers()) parTypes.add(serialize(specifier));
        json.add("parents", parTypes);
        JsonArray genTypes = new JsonArray();
        for (var t : decl.getTypeParameters()) genTypes.add(serialize(t));
        json.add("generic_type_params", genTypes);
        json.add("type_node", serialize(decl.getTypeNode()));
        JsonArray anno = new JsonArray();
        for (var t : decl.getAnnotations()) anno.add(serialize(t));
        json.add("annotations", anno);
        return json;
    }

    private JsonObject serializeInheritanceSpecifier(InheritanceSpecifier specifier) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(specifier));
        json.add("parent_type", serialize(specifier.getParentType()));
        if (specifier.isVirtualBase()) json.addProperty("is_virtual", true);
        return json;
    }

    @NotNull
    private JsonObject serializeEnumDeclaration(@NotNull EnumDeclaration decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        JsonArray modifiers = new JsonArray();
        for (var t : decl.getModifiers()) modifiers.add(enumToValue(t));
        json.add("modifiers", modifiers);
        json.add("name", serialize(decl.getName()));
        JsonArray constants = new JsonArray();
        for (EnumConstantDeclaration constant : decl.getConstants()) {
            constants.add(serialize(constant));
        }
        json.add("constants", constants);
        json.addProperty("scoped", decl.isScoped());
        json.add("type_node", serialize(decl.getTypeNode()));
        JsonArray anno = new JsonArray();
        for (var t : decl.getAnnotations()) anno.add(serialize(t));
        json.add("annotations", anno);
        return json;
    }

    @NotNull
    private JsonObject serializeEnumConstantDeclaration(@NotNull EnumConstantDeclaration constant) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(constant));
        json.add("name", serialize(constant.getName()));
        json.add("value", constant.hasValue() ? serialize(constant.getValue()) : JsonNull.INSTANCE);
        JsonArray modifiers = new JsonArray();
        for (var modifier : constant.getModifiers()) modifiers.add(enumToValue(modifier));
        json.add("modifiers", modifiers);
        JsonArray annotations = new JsonArray();
        for (Annotation annotation : constant.getAnnotations()) annotations.add(serialize(annotation));
        json.add("annotations", annotations);
        return json;
    }

    @NotNull
    private JsonObject serializeSeparatedVariableDeclaration(@NotNull SeparatedVariableDeclaration decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        JsonArray vars = new JsonArray();
        for (var t : decl.getDeclarations()) vars.add(serialize(t));
        json.add("declarations", vars);
        return json;
    }

    @NotNull
    private JsonObject serializeMethodDeclaration(@NotNull MethodDeclaration decl) {
        JsonObject json = new JsonObject();
        if (decl instanceof ObjectConstructorDeclaration) {
            json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        } else if (decl instanceof ObjectDestructorDeclaration) {
            json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        } else {
            json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
            json.add("return_type", serialize(decl.getReturnType()));
        }
        addNodeReference(json, "owner_ref", decl.getOwner());
        json.add("name", serialize(decl.getQualifiedName()));
        JsonArray anno = new JsonArray();
        for (var t : decl.getAnnotations()) anno.add(serialize(t));
        json.add("annotations", anno);
        JsonArray modifiers = new JsonArray();
        for (var t : decl.getModifiers()) modifiers.add(enumToValue(t));
        json.add("modifiers", modifiers);
        JsonArray targets = new JsonArray();
        for (var t : decl.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        if (decl.getPropertyAccessor() != null) {
            json.add("property_accessor", serialize(decl.getPropertyAccessor()));
        }
        json.addProperty("parent_decl_id", decl.getParentDeclaration() == null ? null : decl.getParentDeclaration().getId());
        if (decl.isOverride()) {
            JsonArray overridden = new JsonArray();
            decl.getOverriddenFrom().forEach(ancestor -> overridden.add(ancestor.getId()));
            json.add("overridden_from_ids", overridden);
        }
        // Выводится из modifiers и overridden_from_ids, поэтому при чтении не нужен
        json.addProperty("is_virtual", decl.isVirtual());
        return json;
    }

    private JsonObject serializePropertyAccessor(@NotNull PropertyAccessor accessor) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(accessor));
        json.addProperty("kind", enumToValue(accessor.getKind()));
        json.add("property_name", serialize(accessor.getPropertyName()));
        json.addProperty("property_definition", accessor.isPropertyDefinition());
        json.addProperty("annotation_index", accessor.getAnnotationIndex());
        return json;
    }

    @NotNull
    private JsonObject serializeFunctionDeclaration(@NotNull FunctionDeclaration decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        json.add("return_type", serialize(decl.getReturnType()));
        json.add("name", serialize(decl.getQualifiedName()));
        JsonArray anno = new JsonArray();
        for (var t : decl.getAnnotations()) anno.add(serialize(t));
        json.add("annotations", anno);
        JsonArray targets = new JsonArray();
        for (var t : decl.getArguments()) targets.add(serialize(t));
        json.add("arguments", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeStaticImportAll(@NotNull StaticImportAll decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        json.add("module_name", serialize(decl.getModuleName()));
        return json;
    }

    @NotNull
    private JsonObject serializeStaticImportMembersFromModule(@NotNull StaticImportMembersFromModule decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        json.add("module_name", serialize(decl.getModuleName()));
        JsonArray targets = new JsonArray();
        for (var t : decl.getMembers()) targets.add(serialize(t));
        json.add("members", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeImportAllFromModule(@NotNull ImportAllFromModule decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        json.add("module_name", serialize(decl.getModuleName()));
        return json;
    }

    @NotNull
    private JsonObject serializeImportMembersFromModule(@NotNull ImportMembersFromModule decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        json.add("module_name", serialize(decl.getModuleName()));
        JsonArray targets = new JsonArray();
        for (var t : decl.getMembers()) targets.add(serialize(t));
        json.add("members", targets);
        return json;
    }

    @NotNull
    private JsonObject serializeImportModule(@NotNull ImportModule decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        json.add("module_name", serialize(decl.getModuleName()));
        return json;
    }

    @NotNull
    private JsonObject serializeImportModules(@NotNull ImportModules decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        JsonArray targets = new JsonArray();
        for (var t : decl.getModulesNames()) targets.add(serialize(t));
        json.add("modules", targets);
        return json;
    }

    @NotNull
    private JsonObject serializePackageDeclaration(@NotNull PackageDeclaration decl) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(decl));
        json.add("name", serialize(decl.getPackageName()));
        return json;
    }

    @NotNull
    private JsonObject serializeInfiniteLoop(@NotNull InfiniteLoop loop) {
        JsonObject json = new JsonObject();
        json.addProperty("type", JsonNodeTypeClassMapper.getTypeForNode(loop));
        json.add("body", serialize(loop.getBody()));
        json.addProperty("original_loop_type", enumToValue(loop.getLoopType()));
        if (loop.hasElseBranch()) {
            json.add("elseBranch", serialize(loop.getElseBranch()));
        }
        return withLoopMetadata(loop, json);
    }

    @NotNull
    private JsonObject serializeLoopIterationEstimate(@NotNull LoopIterationEstimate estimate) {
        JsonObject json = new JsonObject();
        json.addProperty("kind", enumToValue(estimate.kind()));
        if (estimate.exactIterations().isPresent()) {
            json.addProperty("exact_iterations", estimate.exactIterations().getAsLong());
        } else {
            json.add("exact_iterations", JsonNull.INSTANCE);
        }
        json.addProperty("reliable", estimate.reliable());
        json.addProperty("direction", enumToValue(estimate.direction()));
        return json;
    }

    @NotNull
    private JsonObject withLoopMetadata(@NotNull Loop loop, @NotNull JsonObject json) {
        loop.getIterationEstimate().ifPresent(estimate -> json.add("iteration_estimate", serializeLoopIterationEstimate(estimate)));
        return json;
    }

    @NotNull
    private JsonObject withNodeMetadata(@NotNull Node node, @NotNull JsonObject json) {
        if (node instanceof Expression expression) {
            expression.getValueEstimate().ifPresent(estimate -> json.add("value_estimate", serializeExpressionValueEstimate(estimate)));
        }
        return json;
    }

    @NotNull
    private JsonObject serializeExpressionValueEstimate(@NotNull ExpressionValueEstimate<?> estimate) {
        JsonObject json = new JsonObject();
        json.add("exact_value", estimate.exactValue().map(this::serializeEstimateValue).orElse(JsonNull.INSTANCE));
        JsonArray possibleValues = new JsonArray();
        for (Object value : estimate.possibleValues()) {
            possibleValues.add(serializeEstimateValue(value));
        }
        json.add("possible_values", possibleValues);
        json.addProperty("reliable", estimate.reliable());
        return json;
    }

    private JsonElement serializeEstimateValue(Object value) {
        if (value == null) {
            return JsonNull.INSTANCE;
        }
        if (value instanceof Boolean boolValue) {
            return new JsonPrimitive(boolValue);
        }
        if (value instanceof Number numberValue) {
            return new JsonPrimitive(numberValue);
        }
        if (value instanceof Character charValue) {
            return new JsonPrimitive(charValue);
        }
        if (value instanceof String stringValue) {
            return new JsonPrimitive(stringValue);
        }
        throw new MeaningTreeSerializationException("Unsupported expression estimate value: " + value.getClass().getName());
    }

    public static String enumToValue(Enum<?> e) {
        if (e == null) {
            return null;
        }
        return TransliterationUtils.camelToSnake(e.name());
    }
}
