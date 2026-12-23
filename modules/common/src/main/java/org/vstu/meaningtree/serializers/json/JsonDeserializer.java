package org.vstu.meaningtree.serializers.json;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.MeaningTree;
import org.vstu.meaningtree.exceptions.MeaningTreeSerializationException;
import org.vstu.meaningtree.iterators.utils.NodeIterable;
import org.vstu.meaningtree.nodes.*;
import org.vstu.meaningtree.nodes.declarations.*;
import org.vstu.meaningtree.nodes.declarations.components.DeclarationArgument;
import org.vstu.meaningtree.nodes.declarations.components.InheritanceSpecifier;
import org.vstu.meaningtree.nodes.declarations.components.PropertyAccessor;
import org.vstu.meaningtree.nodes.declarations.components.VariableDeclarator;
import org.vstu.meaningtree.nodes.definitions.*;
import org.vstu.meaningtree.nodes.definitions.components.DefinitionArgument;
import org.vstu.meaningtree.nodes.enums.AugmentedAssignmentOperator;
import org.vstu.meaningtree.nodes.enums.DeclarationModifier;
import org.vstu.meaningtree.nodes.enums.AccessorKind;
import org.vstu.meaningtree.nodes.enums.CommentStyle;
import org.vstu.meaningtree.nodes.expressions.Identifier;
import org.vstu.meaningtree.nodes.expressions.Literal;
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
import org.vstu.meaningtree.nodes.expressions.newexpr.NewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.ObjectNewExpression;
import org.vstu.meaningtree.nodes.expressions.newexpr.PlacementNewExpression;
import org.vstu.meaningtree.nodes.expressions.other.*;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerMemberAccess;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerMethodCall;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerPackOp;
import org.vstu.meaningtree.nodes.expressions.pointers.PointerUnpackOp;
import org.vstu.meaningtree.nodes.expressions.unary.*;
import org.vstu.meaningtree.nodes.interfaces.Callable;
import org.vstu.meaningtree.utils.analysis.symbols.CallResolution;
import org.vstu.meaningtree.nodes.interfaces.HasComputedType;
import org.vstu.meaningtree.nodes.interfaces.NestedDeclaration;
import org.vstu.meaningtree.nodes.io.*;
import org.vstu.meaningtree.nodes.memory.MemoryAllocationCall;
import org.vstu.meaningtree.nodes.memory.MemoryFreeCall;
import org.vstu.meaningtree.nodes.modules.*;
import org.vstu.meaningtree.nodes.statements.*;
import org.vstu.meaningtree.nodes.statements.assignments.AssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.ChainedAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.assignments.MultipleAssignmentStatement;
import org.vstu.meaningtree.nodes.statements.conditions.IfStatement;
import org.vstu.meaningtree.nodes.statements.conditions.SwitchStatement;
import org.vstu.meaningtree.nodes.statements.conditions.components.*;
import org.vstu.meaningtree.nodes.statements.exceptions.ExceptionCatchStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.RaiseExceptionStatement;
import org.vstu.meaningtree.nodes.statements.exceptions.components.CatchClause;
import org.vstu.meaningtree.nodes.statements.loops.*;
import org.vstu.meaningtree.nodes.statements.loops.control.BreakStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.ContinueStatement;
import org.vstu.meaningtree.nodes.statements.loops.control.GotoStatement;
import org.vstu.meaningtree.nodes.types.*;
import org.vstu.meaningtree.nodes.types.builtin.*;
import org.vstu.meaningtree.nodes.types.containers.*;
import org.vstu.meaningtree.nodes.types.containers.components.Shape;
import org.vstu.meaningtree.serializers.model.Deserializer;
import org.vstu.meaningtree.utils.*;
import org.vstu.meaningtree.utils.analysis.expressions.ExpressionValueEstimate;
import org.vstu.meaningtree.utils.scopes.AllocationResult;
import org.vstu.meaningtree.utils.scopes.AssignmentBinding;
import org.vstu.meaningtree.utils.scopes.OverloadKind;
import org.vstu.meaningtree.utils.scopes.ScopeTable;
import org.vstu.meaningtree.utils.scopes.ScopeTableElement;
import org.vstu.meaningtree.utils.tokens.*;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.*;

@Experimental
public class JsonDeserializer implements Deserializer<JsonObject> {

    private final Map<Long, Node> nodeCache = new HashMap<>();
    private final Map<Long, Token> tokenCache = new HashMap<>();
    private final Field idField;

    /**
     * Отложенные ссылки {@code overridden_from_id}: в отличие от {@code parent_decl_id}, базовый
     * класс может быть объявлен в исходном коде позже наследника, поэтому в момент разбора метода
     * узел предка ещё может отсутствовать в {@link #nodeCache}. Копится по ходу разбора и
     * разрешается одним проходом, когда рекурсия {@link #deserialize(JsonObject)} возвращается
     * на верхний уровень.
     */
    private final Map<MethodDeclaration, List<Long>> pendingOverriddenFrom = new LinkedHashMap<>();

    /**
     * Отложенные ссылки {@code resolved_declaration_id}. Откладываются по той же причине, что и
     * {@link #pendingOverriddenFrom}: вызов может встретиться раньше объявления, которое он
     * вызывает, — как при обращении к функции, объявленной ниже по файлу.
     */
    private final Map<Callable, Long> pendingResolvedDeclarations = new LinkedHashMap<>();
    private int deserializeDepth = 0;
    private JsonObject serializedRoot;
    private boolean legacyNodeIdsReserved;

    public JsonDeserializer() {
        try {
            this.idField =  Node.class.getDeclaredField("_id");
        } catch (NoSuchFieldException e) {
            throw new MeaningTreeSerializationException(e);
        }
    }

    /* -----------------------------
    |      Tree and source map      |
    ------------------------------ */

    @Override
    public MeaningTree deserializeTree(JsonObject json) {
        String type = json.get("type").getAsString();
        if (!"meaning_tree".equals(type)) {
            throw new MeaningTreeSerializationException("Expected meaning_tree, got: " + type);
        }

        Node rootNode = deserialize(json.getAsJsonObject("root_node"));
        MeaningTree tree = new MeaningTree(rootNode);

        if (json.has("labels") && !json.get("labels").isJsonNull()) {
            JsonArray labelsArray = json.getAsJsonArray("labels");
            for (JsonElement labelElement : labelsArray) {
                Label label = deserializeLabel(labelElement.getAsJsonObject());
                tree.setLabel(label);
            }
        }

        return tree;
    }

    @Override
    public SourceMap deserializeSourceMap(JsonObject serialized) {
        if (!serialized.get("type").getAsString().equals("source_map")) {
            throw new MeaningTreeSerializationException("JSON is not a source_map");
        }

        // 1. Basic Fields
        String sourceCode = serialized.get("source_code").getAsString();
        String language = serialized.get("language").getAsString();

        // 2. Root Node: origin может быть как отдельным узлом, так и целым meaning_tree
        JsonObject origin = serialized.getAsJsonObject("origin");
        NodeIterable rootNode = "meaning_tree".equals(originType(origin))
                ? deserializeTree(origin)
                : deserialize(origin);

        // 3. Byte Positions
        Map<Long, Pair<Integer, Integer>> bytePositions = new HashMap<>();
        if (serialized.has("byte_positions")) {
            JsonObject map = serialized.getAsJsonObject("byte_positions");
            for (String key : map.keySet()) {
                JsonArray posArr = map.getAsJsonArray(key);
                bytePositions.put(
                        Long.parseLong(key),
                        Pair.of(posArr.get(0).getAsInt(), posArr.get(1).getAsInt())
                );
            }
        }

        ScopeTable renderScopeTable = readScopeTable(serialized, "render_scope_table");
        if (renderScopeTable == null) {
            // Карты, записанные до разделения таблиц, несли одну — она описывала напечатанный код.
            renderScopeTable = readScopeTable(serialized, "scope_table");
        }
        if (renderScopeTable == null) {
            renderScopeTable = new ScopeTable();
        }
        ScopeTable originScopeTable = readScopeTable(serialized, "origin_scope_table");

        Map<String, Number> metrics = new LinkedHashMap<>();
        if (serialized.has("metrics") && !serialized.get("metrics").isJsonNull()) {
            JsonObject metricsObject = serialized.getAsJsonObject("metrics");
            for (String key : metricsObject.keySet()) {
                JsonPrimitive metric = metricsObject.getAsJsonPrimitive(key);
                if (metric.isNumber()) {
                    metrics.put(key, metric.getAsNumber());
                }
            }
        }

        String projectRootPath = serialized.has("project_root_path") && !serialized.get("project_root_path").isJsonNull()
                ? serialized.get("project_root_path").getAsString()
                : null;
        String projectFileRelPath = serialized.has("project_file_rel_path") && !serialized.get("project_file_rel_path").isJsonNull()
                ? serialized.get("project_file_rel_path").getAsString()
                : null;

        return new SourceMap(sourceCode, rootNode, bytePositions, renderScopeTable, originScopeTable,
                language, metrics, projectRootPath, projectFileRelPath);
    }

    @Nullable
    private ScopeTable readScopeTable(JsonObject serialized, String field) {
        return serialized.has(field) && !serialized.get(field).isJsonNull()
                ? deserializeScopeTable(serialized.getAsJsonObject(field))
                : null;
    }

    private String originType(JsonObject origin) {
        return origin != null && origin.has("type") && origin.get("type").isJsonPrimitive()
                ? origin.get("type").getAsString()
                : null;
    }

    /**
     * Восстанавливает таблицу областей видимости.
     * <p>
     * Таблица ссылается на узлы дерева по их id, поэтому дерево должно быть разобрано
     * <b>этим же</b> экземпляром десериализатора и до вызова этого метода: иначе ссылки не с
     * чем сопоставить. Внутри {@link #deserializeSourceMap} порядок соблюдён.
     */
    public ScopeTable deserializeScopeTable(JsonObject json) {
        if (!json.get("type").getAsString().equals("scope_table")) {
            throw new MeaningTreeSerializationException("JSON is not a scope_table");
        }

        ScopeTable scopeTable = new ScopeTable();
        JsonObject symbols = objectSection(json, "symbols");
        JsonObject types = objectSection(json, "types");

        for (JsonObject item : arrayObjects(symbols, "declarations")) {
            SimpleIdentifier name = deserializeScopeSimpleIdentifier(item.get("name"));
            Declaration declaration = resolveScopeNode(item.getAsJsonObject("declaration"), Declaration.class);
            scopeTable.registerDeclaration(name, declaration);
        }

        for (JsonObject item : arrayObjects(types, "declared_types")) {
            Identifier name = deserializeScopeIdentifier(item.get("name"));
            Type type = resolveScopeType(item.getAsJsonObject("type_ref"));
            scopeTable.registerType(name, type);
        }

        for (JsonObject item : arrayObjects(types, "type_declarations")) {
            Type type = resolveScopeType(item.getAsJsonObject("type_ref"));
            Declaration declaration = resolveScopeNode(item.getAsJsonObject("declaration"), Declaration.class);
            scopeTable.registerTypeDeclaration(type, declaration);
        }

        for (JsonObject item : arrayObjects(types, "hierarchy")) {
            Type type = resolveScopeType(item.getAsJsonObject("type_ref"));
            if (!(type instanceof UserType userType)) {
                throw new MeaningTreeSerializationException("Scope hierarchy item is not a user type: " + item);
            }

            var parents = new java.util.LinkedHashMap<UserType, Boolean>();
            for (JsonElement parentElement : item.getAsJsonArray("parents")) {
                Type parent = resolveScopeType(parentElement.getAsJsonObject());
                if (!(parent instanceof UserType parentUserType)) {
                    throw new MeaningTreeSerializationException("Scope hierarchy parent is not a user type: " + parentElement);
                }
                JsonObject parentJson = parentElement.getAsJsonObject();
                parents.put(parentUserType, parentJson.has("is_virtual") && parentJson.get("is_virtual").getAsBoolean());
            }
            scopeTable.typeHierarchy().register(userType, parents);
        }

        for (JsonObject item : arrayObjects(symbols, "definitions")) {
            Declaration declaration = resolveScopeNode(item.getAsJsonObject("declaration"), Declaration.class);
            Definition definition = resolveScopeNode(item.getAsJsonObject("definition"), Definition.class);
            scopeTable.registerDefinition(declaration, definition);
        }

        // Старые документы секции не содержат: до появления перегрузок групп не было.
        // Их отсутствие — это «групп не строили», ровно как при skipOptimizations.
        for (JsonObject item : arrayObjects(symbols, "overload_groups")) {
            deserializeOverloadGroup(scopeTable, item);
        }

        JsonObject imports = objectSection(json, "imports");
        String importsFieldName = imports.has("items") ? "items" : "imports";
        for (JsonObject item : arrayObjects(imports, importsFieldName)) {
            scopeTable.registerImport(resolveScopeNode(item, Import.class));
        }

        // Правило связывания выставляется до восстановления областей: отсутствие поля
        // означает документ, записанный до его появления, и там правило было ENCLOSING
        if (json.has("assignment_binding") && !json.get("assignment_binding").isJsonNull()) {
            scopeTable.setAssignmentBinding(
                    parseEnum(AssignmentBinding.class, json.get("assignment_binding").getAsString()));
        }
        // Отсутствие поля — документ, записанный до его появления; тогда правило было OBJECT
        if (json.has("allocation_result") && !json.get("allocation_result").isJsonNull()) {
            scopeTable.setAllocationResult(
                    parseEnum(AllocationResult.class, json.get("allocation_result").getAsString()));
        }

        restoreScopes(json, scopeTable);
        if (json.has("current_scope_id") && !json.get("current_scope_id").isJsonNull()) {
            scopeTable.setCurrentScope(json.get("current_scope_id").getAsLong());
        }

        return scopeTable;
    }

    /**
     * Восстанавливает группу перегрузок и вместе с ней индекс членов типа: индекс не пишется в
     * документ отдельно, потому что полностью выводится из групп с владельцем.
     */
    private void deserializeOverloadGroup(ScopeTable scopeTable, JsonObject item) {
        SimpleIdentifier name = deserializeScopeSimpleIdentifier(item.get("name"));
        OverloadKind kind = parseEnum(OverloadKind.class, item.get("kind").getAsString());

        UserType owner = null;
        if (item.has("owner") && !item.get("owner").isJsonNull()) {
            Type ownerType = resolveScopeType(item.getAsJsonObject("owner"));
            if (!(ownerType instanceof UserType userType)) {
                throw new MeaningTreeSerializationException("Overload group owner is not a user type: " + item);
            }
            owner = userType;
        }

        List<FunctionDeclaration> declarations = new ArrayList<>();
        for (JsonObject declarationItem : arrayObjects(item, "declarations")) {
            declarations.add(resolveScopeNode(declarationItem, FunctionDeclaration.class));
        }

        if (owner != null) {
            for (FunctionDeclaration declaration : declarations) {
                scopeTable.registerMember(owner, declaration);
            }
        }
        scopeTable.registerOverloadGroup(item.get("scope_id").getAsLong(), name, kind, owner, declarations);
    }

    private void restoreScopes(JsonObject json, ScopeTable scopeTable) {
        for (JsonObject item : arrayObjects(json, "scopes")) {
            long id = item.get("id").getAsLong();
            Long parentId = item.has("parent_id") && !item.get("parent_id").isJsonNull()
                    ? item.get("parent_id").getAsLong()
                    : null;
            Node owner = item.has("owner_ast_id") && !item.get("owner_ast_id").isJsonNull()
                    ? nodeCache.get(item.get("owner_ast_id").getAsLong())
                    : null;
            scopeTable.restoreScope(id, parentId, owner);
        }

        for (JsonObject item : arrayObjects(json, "scopes")) {
            ScopeTableElement scope = scopeTable.findScope(item.get("id").getAsLong()).orElseThrow();

            for (JsonObject variable : arrayObjects(item, "variables")) {
                SimpleIdentifier name = deserializeScopeSimpleIdentifier(variable.get("name"));
                Type type = resolveScopeType(variable.getAsJsonObject("type_ref"));
                VariableDeclaration declaration = variable.has("declaration") && !variable.get("declaration").isJsonNull()
                        ? resolveScopeNode(variable.getAsJsonObject("declaration"), VariableDeclaration.class)
                        : null;
                scope.restoreVariable(name, type, declaration);
            }

            for (JsonObject declarationItem : arrayObjects(item, "declarations")) {
                SimpleIdentifier name = deserializeScopeSimpleIdentifier(declarationItem.get("name"));
                Declaration declaration = resolveScopeNode(declarationItem.getAsJsonObject("declaration"), Declaration.class);
                scope.registerDeclaration(name, declaration);
            }

            for (JsonObject typeItem : arrayObjects(item, "declared_types")) {
                Identifier name = deserializeScopeIdentifier(typeItem.get("name"));
                Type type = resolveScopeType(typeItem.getAsJsonObject("type_ref"));
                scope.registerType(name, type);
            }

            for (JsonObject typeDeclarationItem : arrayObjects(item, "type_declarations")) {
                Type type = resolveScopeType(typeDeclarationItem.getAsJsonObject("type_ref"));
                Declaration declaration = resolveScopeNode(typeDeclarationItem.getAsJsonObject("declaration"), Declaration.class);
                scope.registerTypeDeclaration(type, declaration);
            }

            // Привязки восстанавливаются вторым проходом, когда все области уже созданы:
            // цель — область-предок, а ссылка на неё в документе идёт по идентификатору
            for (JsonObject rebindItem : arrayObjects(item, "rebinds")) {
                SimpleIdentifier name = deserializeScopeSimpleIdentifier(rebindItem.get("name"));
                ScopeTableElement target = scopeTable.findScope(rebindItem.get("scope_id").getAsLong())
                        .orElseThrow(() -> new MeaningTreeSerializationException(
                                "Unknown scope binding target: " + rebindItem));
                scope.rebindName(name, target);
            }
        }
    }

    private JsonObject objectSection(JsonObject json, String fieldName) {
        if (json.has(fieldName) && json.get(fieldName).isJsonObject()) {
            return json.getAsJsonObject(fieldName);
        }
        return json;
    }

    private List<JsonObject> arrayObjects(JsonObject json, String fieldName) {
        if (!json.has(fieldName) || json.get(fieldName).isJsonNull()) {
            return List.of();
        }

        List<JsonObject> objects = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray(fieldName)) {
            objects.add(element.getAsJsonObject());
        }
        return objects;
    }

    private SimpleIdentifier deserializeScopeSimpleIdentifier(JsonElement json) {
        Identifier identifier = deserializeScopeIdentifier(json);
        if (identifier instanceof SimpleIdentifier simpleIdentifier) {
            return simpleIdentifier;
        }
        throw new MeaningTreeSerializationException("Expected simple scope identifier, got: " + identifier);
    }

    private Identifier deserializeScopeIdentifier(JsonElement json) {
        if (json == null || json.isJsonNull()) {
            throw new MeaningTreeSerializationException("Scope identifier is missing");
        }
        return new SimpleIdentifier(json.getAsString());
    }

    private Type resolveScopeType(JsonObject json) {
        Node node = resolveNullableScopeNode(json);
        if (node instanceof Type type) {
            return type;
        }

        if (json.has("type") && !json.get("type").isJsonNull()) {
            return (Type) deserialize(json);
        }

        if (json.has("repr_name") && !json.get("repr_name").isJsonNull()) {
            return new org.vstu.meaningtree.nodes.types.user.Class(new SimpleIdentifier(json.get("repr_name").getAsString()));
        }

        throw new MeaningTreeSerializationException("Cannot resolve scope type: " + json);
    }

    private <T extends Node> T resolveScopeNode(JsonObject json, java.lang.Class<T> expectedClass) {
        Node node = resolveNullableScopeNode(json);
        if (node == null) {
            throw new MeaningTreeSerializationException("Scope node is missing: " + json);
        }
        if (!expectedClass.isInstance(node)) {
            throw new MeaningTreeSerializationException(
                    "Expected " + expectedClass.getSimpleName() + ", got: " + node.getClass().getSimpleName()
            );
        }
        return expectedClass.cast(node);
    }

    private Node resolveNullableScopeNode(JsonObject json) {
        if (json == null) {
            return null;
        }
        JsonElement idElement = null;
        if (json.has("ast_id") && !json.get("ast_id").isJsonNull()) {
            idElement = json.get("ast_id");
        } else if (json.has("id") && !json.get("id").isJsonNull()) {
            idElement = json.get("id");
        }
        if (idElement == null) {
            return null;
        }
        long id = idElement.getAsLong();
        return nodeCache.get(id);
    }

    /* -----------------------------
    |            Tokens             |
    ------------------------------ */

    @Override
    public TokenList deserializeTokens(JsonObject json) {
        String type = json.get("type").getAsString();
        if (!"tokens".equals(type)) {
            throw new MeaningTreeSerializationException("Expected tokens, got: " + type);
        }

        TokenList tokenList = new TokenList();
        JsonArray itemsArray = json.getAsJsonArray("items");
        for (JsonElement element : itemsArray) {
            Token token = deserializeToken(element.getAsJsonObject());
            if (token != null) {
                tokenList.add(token);
            }
        }

        return tokenList;
    }

    @Override
    public Token deserializeToken(JsonObject json) {
        if (json == null) {
            return null;
        }

        String tokenType = json.get("token_type").getAsString();
        String value = json.get("value").getAsString();
        long id = json.get("id").getAsLong();

        TokenType type = parseEnum(TokenType.class, tokenType);
        Token token;

        boolean isPseudo = json.get("is_pseudo").getAsBoolean();

        if (json.has("precedence")) {
            // OperatorToken
            int precedence = json.get("precedence").getAsInt();
            OperatorAssociativity assoc = parseEnum(OperatorAssociativity.class, json.get("associativity").getAsString());
            OperatorArity arity = parseEnum(OperatorArity.class, json.get("arity").getAsString());
            boolean isStrictOrder = json.get("is_strict_order").getAsBoolean();

            OperatorTokenPosition tokenPos = null;
            if (json.has("token_position")) {
                tokenPos = parseEnum(OperatorTokenPosition.class, json.get("token_position").getAsString());
            }

            OperatorType additionalOpType = null;
            if (json.has("optype_metadata") && !json.get("optype_metadata").isJsonNull()) {
                additionalOpType = parseEnum(OperatorType.class, json.get("optype_metadata").getAsString());
            }

            if (json.has("token_values")) {
                // ComplexOperatorToken
                JsonArray tokenValues = json.getAsJsonArray("token_values");
                String[] complexTokenValues = new String[tokenValues.size()];
                for (int i = 0; i < tokenValues.size(); i++) {
                    complexTokenValues[i] = tokenValues.get(i).getAsString();
                }
                int positionOfToken = json.get("token_position").getAsInt();
                token = new ComplexOperatorToken(positionOfToken, value, type, tokenPos, precedence, assoc, arity, isStrictOrder, complexTokenValues);
            } else {
                token = new OperatorToken(value, type, precedence, assoc, arity, isStrictOrder, tokenPos, additionalOpType);
            }

            if (json.has("first_evaluated_operand") && !json.get("first_evaluated_operand").isJsonNull()) {
                OperandPosition firstOp = parseEnum(OperandPosition.class, json.get("first_evaluated_operand").getAsString());
                ((OperatorToken) token).setFirstOperandToEvaluation(firstOp);
            }
        } else if (json.has("operand_of")) {
            // OperandToken
            token = new OperandToken(value, type);
            // Metadata will be set after all tokens are deserialized
        } else if (isPseudo) {
            if (json.has("has_newlines")) {
                token = new Whitespace(value, type);
            } else {
                token = new PseudoToken(value, type);
                if (json.has("metadata") && !json.get("metadata").isJsonNull()) {
                    ((PseudoToken) token).setAttribute(json.get("metadata"));
                }
            }
        } else {
            token = new Token(value, type);
        }

        if (json.has("byte_pos") && !json.get("byte_pos").isJsonNull()) {
            JsonArray bytePos = json.getAsJsonArray("byte_pos");
            token.setBytePosition(new BytePosition(bytePos.get(0).getAsInt(), bytePos.get(1).getAsInt()));
        }

        tokenCache.put(id, token);
        return token;
    }

    /* -----------------------------
    |           AST nodes           |
    ------------------------------ */

    @Override
    public Node deserialize(JsonObject json) {
        if (json == null) {
            return null;
        }

        if (deserializeDepth == 0) {
            serializedRoot = json;
            legacyNodeIdsReserved = false;
        }
        deserializeDepth++;
        try {
            return deserializeNode(json);
        } finally {
            deserializeDepth--;
            if (deserializeDepth == 0) {
                flushPendingOverriddenFrom();
                flushPendingResolvedDeclarations();
                serializedRoot = null;
            }
        }
    }

    private Node deserializeNode(JsonObject json) {
        String type = json.get("type").getAsString();
        long id = json.get("id").getAsLong();

        Node node = deserializeNodeByType(type, json);

        if (node instanceof Type restoredType) {
            if (json.has("is_const") && !json.get("is_const").isJsonNull()) {
                restoredType.setConst(json.get("is_const").getAsBoolean());
            }
            if (json.has("is_forward_reference") && !json.get("is_forward_reference").isJsonNull()) {
                restoredType.setForwardReference(json.get("is_forward_reference").getAsBoolean());
            }
            if (json.has("is_boxed") && !json.get("is_boxed").isJsonNull()) {
                restoredType.setBoxed(json.get("is_boxed").getAsBoolean());
            }
            if (json.has("is_nullable") && !json.get("is_nullable").isJsonNull()) {
                restoredType.setNullable(json.get("is_nullable").getAsBoolean());
            }
        }

        if (node instanceof Statement stmt && json.has("jump_label")) {
            stmt.setJumpLabel((JumpLabel) deserialize(json.getAsJsonObject("jump_label")));
        }

        if (node instanceof Import importNode && json.has("resolver_metadata")
                && !json.get("resolver_metadata").isJsonNull()) {
            importNode.setResolverMetadata(
                    deserializeImportResolverMetadata(json.getAsJsonObject("resolver_metadata")));
        }

        try {
            idField.setAccessible(true);
            idField.set(node, id);
            idField.setAccessible(false);
        } catch (IllegalAccessException e) { }

        if (node != null) {
            nodeCache.put(id, node);

            if (json.has("labels") && !json.get("labels").isJsonNull()) {
                JsonArray labelsArray = json.getAsJsonArray("labels");
                for (JsonElement labelElement : labelsArray) {
                    Label label = deserializeLabel(labelElement.getAsJsonObject());
                    node.setLabel(label);
                }
            }

            if (json.has("trailing_comments") && !json.get("trailing_comments").isJsonNull()) {
                for (JsonElement comment : json.getAsJsonArray("trailing_comments")) {
                    node.addTrailingComment((Comment) deserialize(comment.getAsJsonObject()));
                }
            }

            restoreParentDeclaration(node, json);
            registerPendingOverriddenFrom(node, json);
            registerPendingResolvedDeclaration(node, json);

            if (node instanceof Expression expression && json.has("value_estimate") && !json.get("value_estimate").isJsonNull()) {
                expression.setValueEstimate(deserializeExpressionValueEstimate(json.getAsJsonObject("value_estimate")));
            }

            if (node instanceof HasComputedType computedType && json.has("real_type") && !json.get("real_type").isJsonNull()) {
                computedType.setRealType((Type) deserialize(json.getAsJsonObject("real_type")));
            }
        }

        return node;
    }

    private Node deserializeNodeByType(String type, JsonObject json) {
        return switch (type) {
            // Math operators
            case "add_operator" -> new AddOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "sub_operator" -> new SubOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "mul_operator" -> new MulOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "div_operator" -> new DivOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "mod_operator" -> new ModOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "matrix_mul_operator", "mat_mul_operator" -> new MatMulOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "floor_div_operator" -> new FloorDivOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "pow_operator" -> new PowOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );

            // Comparison operators
            case "eq_operator" -> new EqOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "not_eq_operator" -> new NotEqOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "ge_operator" -> new GeOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "gt_operator" -> new GtOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "le_operator" -> new LeOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "lt_operator" -> new LtOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "reference_eq_operator" -> new ReferenceEqOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand")),
                    json.get("is_negative").getAsBoolean() // Default to non-negative
            );
            case "three_way_comparison", "three_way_comparison_operator" -> new ThreeWayComparisonOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );

            // Logical operators
            case "short_circuit_and_operator" -> new ShortCircuitAndOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "short_circuit_or_operator" -> new ShortCircuitOrOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "long_circuit_and_operator" -> new LongCircuitAndOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "long_circuit_or_operator" -> new LongCircuitOrOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "not_operator" -> new NotOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );

            // Bitwise operators
            case "bitwise_and_operator" -> new BitwiseAndOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "bitwise_or_operator" -> new BitwiseOrOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "xor_operator" -> new XorOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "inversion_operator" -> new InversionOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "left_shift_operator" -> new LeftShiftOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );
            case "right_shift_operator" -> new RightShiftOp(
                    deserializeExpression(json.getAsJsonObject("left_operand")),
                    deserializeExpression(json.getAsJsonObject("right_operand"))
            );

            // Unary operators
            case "unary_minus_operator" -> new UnaryMinusOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "unary_plus_operator" -> new UnaryPlusOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "unary_postfix_inc_operator", "postfix_increment_operator" -> new PostfixIncrementOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "unary_postfix_dec_operator", "postfix_decrement_operator" -> new PostfixDecrementOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "unary_prefix_inc_operator", "prefix_increment_operator" -> new PrefixIncrementOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "unary_prefix_dec_operator", "prefix_decrement_operator" -> new PrefixDecrementOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );

            // Literals
            case "float_literal" -> new FloatLiteral(
                    json.get("value").getAsString(),
                    json.get("is_double").getAsBoolean()
            );
            case "int_literal" -> deserializeIntegerLiteral(json);
            case "string_literal" -> StringLiteral.fromUnescaped(
                    json.get("value").getAsString(),
                    StringLiteral.Type.NONE
            );
            case "bool_literal" -> new BoolLiteral(
                    json.get("value").getAsBoolean()
            );
            case "char_literal", "character_literal" -> new CharacterLiteral(
                    json.get("value").getAsInt()
            );
            case "null_literal" -> new NullLiteral();
            case "array_literal" -> withTypeHint(new ArrayLiteral(
                    deserializeExpressionList(json.getAsJsonArray("elements"))
            ), json);
            case "list_literal" -> withTypeHint(new ListLiteral(
                    deserializeExpressionList(json.getAsJsonArray("elements"))
            ), json);
            case "set_literal" -> withTypeHint(new SetLiteral(
                    deserializeExpressionList(json.getAsJsonArray("elements"))
            ), json);
            case "unmodifiable_list_literal" -> withTypeHint(new UnmodifiableListLiteral(
                    deserializeExpressionList(json.getAsJsonArray("elements"))
            ), json);
            case "interpolated_string_literal" -> {
                StringLiteral.Type stringType = parseEnum(StringLiteral.Type.class, json.get("type").getAsString());
                List<Expression> components = deserializeExpressionList(json.getAsJsonArray("components"));
                yield new InterpolatedStringLiteral(stringType, components);
            }

            // Identifiers
            case "identifier" -> new SimpleIdentifier(
                    json.get("name").getAsString()
            );
            case "qualified_identifier" -> new QualifiedIdentifier(
                    (Identifier) deserialize(json.getAsJsonObject("scope")),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("member"))
            );
            case "scoped_identifier" -> {
                List<SimpleIdentifier> identifiers = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("identifiers");
                for (JsonElement elem : array) {
                    identifiers.add((SimpleIdentifier) deserialize(elem.getAsJsonObject()));
                }
                yield new ScopedIdentifier(identifiers);
            }
            case "self_reference" -> new SelfReference(
                    json.get("name").getAsString()
            );
            case "super_class_reference" -> new SuperClassReference();
            case "jump_label" -> new JumpLabel(json.get("name").getAsString());

            // Expressions
            case "parenthesized_expression" -> new ParenthesizedExpression(
                    deserializeExpression(json.getAsJsonObject("expression"))
            );
            case "assignment_expression" -> new AssignmentExpression(
                    deserializeExpression(json.getAsJsonObject("target")),
                    deserializeExpression(json.getAsJsonObject("value")),
                    deserializeAugmentedOperator(json)
            );
            case "member_access" -> new MemberAccess(
                    deserializeExpression(json.getAsJsonObject("expression")),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("member"))
            );
            case "index_expression" -> new IndexExpression(
                    deserializeExpression(json.getAsJsonObject("expr")),
                    deserializeExpression(json.getAsJsonObject("index"))
            );
            case "function_call" -> new FunctionCall(
                    deserializeExpression(json.getAsJsonObject("function")),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            );
            case "method_call" -> new MethodCall(
                    deserializeExpression(json.getAsJsonObject("receiver")),
                    json.has("qualifier") && !json.get("qualifier").isJsonNull() ? (Identifier) deserialize(json.getAsJsonObject("qualifier")) : null,
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("method_name")),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            );
            case "pointer_method_call" -> new PointerMethodCall(
                    deserializeExpression(json.getAsJsonObject("receiver")),
                    json.has("qualifier") && !json.get("qualifier").isJsonNull() ? (Identifier) deserialize(json.getAsJsonObject("qualifier")) : null,
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("method_name")),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            );
            case "constructor_call" -> new ConstructorCall(
                    (Type) deserialize(json.getAsJsonObject("owner")),
                    json.has("base_class_call") && json.get("base_class_call").getAsBoolean(),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            );
            case "destructor_call" -> new DestructorCall(
                    (Type) deserialize(json.getAsJsonObject("owner"))
            );
            case "ternary_operator" -> new TernaryOperator(
                    deserializeExpression(json.getAsJsonObject("condition")),
                    deserializeExpression(json.getAsJsonObject("true_expression")),
                    deserializeExpression(json.getAsJsonObject("false_expression"))
            );
            case "instance_of_operator" -> new InstanceOfOp(
                    deserializeExpression(json.getAsJsonObject("expression")),
                    (Type) deserialize(json.getAsJsonObject("target_type"))
            );
            case "contains_operator" -> new ContainsOp(
                    deserializeExpression(json.getAsJsonObject("element")),
                    deserializeExpression(json.getAsJsonObject("collection")),
                    json.get("is_negative").getAsBoolean()
            );
            case "cast_type_expression" -> new CastTypeExpression(
                    (Type) deserialize(json.getAsJsonObject("target_type")),
                    deserializeExpression(json.getAsJsonObject("value"))
            );
            case "sizeof_expression" -> new SizeofExpression(
                    deserializeExpression(json.getAsJsonObject("value"))
            );
            case "range" -> {
                Expression start = json.has("start") && !json.get("start").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("start")) : null;
                Expression stop = json.has("stop") && !json.get("stop").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("stop")) : null;
                Expression step = json.has("step") && !json.get("step").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("step")) : null;
                boolean isExcludingStart = json.get("isExcludingStart").getAsBoolean();
                boolean isExcludingEnd = json.get("isExcludingEnd").getAsBoolean();
                JsonElement directionElement = json.has("direction") ? json.get("direction") : json.get("rangeType");
                Range.Direction direction = directionElement != null && !directionElement.isJsonNull()
                        ? parseEnum(Range.Direction.class, directionElement.getAsString())
                        : Range.Direction.UNKNOWN;
                Range range = new Range(start, stop, step, isExcludingStart, isExcludingEnd, direction);
                if (json.has("iteration_estimate") && !json.get("iteration_estimate").isJsonNull()) {
                    range.setIterationEstimate(deserializeLoopIterationEstimate(json.getAsJsonObject("iteration_estimate")));
                }
                yield range;
            }
            case "key_value_pair" -> new KeyValuePair(
                    deserializeExpression(json.getAsJsonObject("key")),
                    deserializeExpression(json.getAsJsonObject("value"))
            );
            case "array_initializer" -> new ArrayInitializer(
                    deserializeExpressionList(json.getAsJsonArray("elements"))
            );
            case "comma_expression" -> new CommaExpression(
                    deserializeExpressionList(json.getAsJsonArray("expressions"))
            );
            case "expression_sequence" -> new ExpressionSequence(
                    deserializeExpressionList(json.getAsJsonArray("expressions"))
            );
            case "delete_expression" -> new DeleteExpression(
                    deserializeExpression(json.getAsJsonObject("expr"))
            );
            case "object_new_expression" -> restoreStackAllocation(new ObjectNewExpression(
                    (Type) deserialize(json.getAsJsonObject("target_type")),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            ), json);
            case "placement_new_expression" -> restoreStackAllocation(new PlacementNewExpression(
                    (Type) deserialize(json.getAsJsonObject("target_type")),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            ), json);
            case "pointer_member_access" -> new PointerMemberAccess(
                    deserializeExpression(json.getAsJsonObject("expression")),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("member"))
            );
            case "pointer_pack", "pointer_pack_operator" -> new PointerPackOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "pointer_unpack", "pointer_unpack_operator" -> new PointerUnpackOp(
                    deserializeExpression(json.getAsJsonObject("operand"))
            );
            case "compound_comparison" -> {
                JsonArray comparisonsArray = json.getAsJsonArray("comparisons");
                List<BinaryComparison> comparisons = new ArrayList<>();
                for (JsonElement elem : comparisonsArray) {
                    JsonObject compJson = elem.getAsJsonObject();
                    Expression left = deserializeExpression(compJson.getAsJsonObject("left"));
                    Expression right = deserializeExpression(compJson.getAsJsonObject("right"));
                    String operator = compJson.get("operator").getAsString();

                    BinaryComparison comp = switch (operator) {
                        case "eq_operator" -> new EqOp(left, right);
                        case "not_eq_operator" -> new NotEqOp(left, right);
                        case "ge_operator" -> new GeOp(left, right);
                        case "gt_operator" -> new GtOp(left, right);
                        case "le_operator" -> new LeOp(left, right);
                        case "lt_operator" -> new LtOp(left, right);
                        default -> throw new MeaningTreeSerializationException("Unknown comparison operator: " + operator);
                    };
                    comparisons.add(comp);
                }
                yield new CompoundComparison(comparisons);
            }

            // Comprehensions
            case "container_based_comprehension" -> {
                Comprehension.ComprehensionItem item = deserializeComprehensionItem(json.getAsJsonObject("item"));
                VariableDeclaration containerItem = (VariableDeclaration) deserialize(json.getAsJsonObject("container_item"));
                Expression container = deserializeExpression(json.getAsJsonObject("container"));
                Expression condition = deserializeNullableExpression(json, "condition");
                yield new ContainerBasedComprehension(item, containerItem, container, condition);
            }
            case "range_based_comprehension" -> {
                Comprehension.ComprehensionItem item = deserializeComprehensionItem(json.getAsJsonObject("item"));
                SimpleIdentifier identifier = (SimpleIdentifier) deserialize(json.getAsJsonObject("identifier"));
                Range range = (Range) deserialize(json.getAsJsonObject("range"));
                Expression condition = deserializeNullableExpression(json, "condition");
                yield new RangeBasedComprehension(item, identifier, range, condition);
            }

            // IO
            case "format_input" -> new FormatInput(
                    deserializeExpression(json.getAsJsonObject("format_string")),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            );
            case "format_print" -> {
                Expression formatString = deserializeExpression(json.getAsJsonObject("format_string"));
                List<Expression> args = deserializeExpressionList(json.getAsJsonArray("arguments"));
                yield new FormatPrint(formatString, args);
            }
            case "input_command" -> new InputCommand(
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            );
            case "pointer_input_command" -> new PointerInputCommand(
                    deserializeExpression(json.getAsJsonObject("target")),
                    deserializeExpressionList(json.getAsJsonArray("arguments"))
            );
            case "print_values" -> {
                List<Expression> values = deserializeExpressionList(json.getAsJsonArray("arguments"));
                StringLiteral separator = json.has("separator") && !json.get("separator").isJsonNull()
                        ? (StringLiteral) deserialize(json.getAsJsonObject("separator")) : null;
                StringLiteral end = json.has("end") && !json.get("end").isJsonNull()
                        ? (StringLiteral) deserialize(json.getAsJsonObject("end")) : null;
                yield new PrintValues(values, separator, end);
            }

            // Memory
            case "memory_allocation_call" -> {
                Expression function = deserializeExpression(json.getAsJsonObject("function"));
                List<Expression> args = deserializeExpressionList(json.getAsJsonArray("arguments"));
                boolean isClear = json.get("is_clear").getAsBoolean();
                // Simplified - need to extract type and objectCount from args
                Type placeholder = new IntType(); // Placeholder
                Expression objectCount = args.isEmpty() ? new IntegerLiteral(1) : args.get(0);
                yield new MemoryAllocationCall(placeholder, objectCount, isClear);
            }
            case "memory_free_call" -> new MemoryFreeCall(
                    deserializeExpression(json.getAsJsonObject("value"))
            );

            // Modules
            case "alias" -> new Alias(
                    (Identifier) deserialize(json.getAsJsonObject("realName")),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("alias"))
            );
            case "import_module" -> new ImportModule(
                    (Identifier) deserialize(json.getAsJsonObject("module_name"))
            );
            case "import_modules" -> {
                List<Identifier> modules = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("modules");
                for (JsonElement elem : array) {
                    modules.add((Identifier) deserialize(elem.getAsJsonObject()));
                }
                yield new ImportModules(modules);
            }
            case "import_all_from_module" -> new ImportAllFromModule(
                    (Identifier) deserialize(json.getAsJsonObject("module_name"))
            );
            case "import_members_from_module" -> {
                Identifier moduleName = (Identifier) deserialize(json.getAsJsonObject("module_name"));
                List<Identifier> members = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("members");
                for (JsonElement elem : array) {
                    members.add((Identifier) deserialize(elem.getAsJsonObject()));
                }
                yield new ImportMembersFromModule(moduleName, members);
            }
            case "static_import_all" ->
                    new StaticImportAll((Identifier) deserialize(json.getAsJsonObject("module_name")));
            case "static_import_members_from_module" -> {
                Identifier moduleName = (Identifier) deserialize(json.getAsJsonObject("module_name"));
                List<Identifier> members = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("members");
                for (JsonElement elem : array) {
                    members.add((Identifier) deserialize(elem.getAsJsonObject()));
                }
                yield new StaticImportMembersFromModule(moduleName, members);
            }
            case "package_declaration" ->
                    new PackageDeclaration((Identifier) deserialize(json.getAsJsonObject("name")));
            // Statements
            case "assignment_statement" -> new AssignmentStatement(
                    deserializeExpression(json.getAsJsonObject("target")),
                    deserializeExpression(json.getAsJsonObject("value")),
                    deserializeAugmentedOperator(json)
            );
            case "chained_assignment_statement" -> {
                List<Expression> targets = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("targets");
                for (JsonElement elem : array) {
                    targets.add(deserializeExpression(elem.getAsJsonObject()));
                }
                List<VariableDeclaration> declarations = new ArrayList<>();
                for (JsonElement elem : json.getAsJsonArray("variable_declarations")) {
                    declarations.add((VariableDeclaration) deserialize(elem.getAsJsonObject()));
                }
                yield new ChainedAssignmentStatement(
                        targets,
                        deserializeExpression(json.getAsJsonObject("value")),
                        declarations
                );
            }
            case "multiple_assignment_statement" -> {
                List<AssignmentStatement> statements = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("targets");
                for (JsonElement elem : array) {
                    statements.add((AssignmentStatement) deserialize(elem.getAsJsonObject()));
                }
                yield new MultipleAssignmentStatement(statements);
            }
            case "variable_declaration" -> deserializeVariableDeclaration(json);
            case "field_declaration" -> {
                Type varType = (Type) deserialize(json.getAsJsonObject("var_type"));
                List<DeclarationModifier> modifiers = deserializeModifiers(json.getAsJsonArray("modifiers"));
                List<VariableDeclarator> declarators = deserializeVariableDeclarators(json.getAsJsonArray("declarators"));
                yield new FieldDeclaration(varType, modifiers, declarators);
            }
            case "separated_variable_declaration" -> {
                List<VariableDeclaration> declarations = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("declarations");
                for (JsonElement elem : array) {
                    declarations.add((VariableDeclaration) deserialize(elem.getAsJsonObject()));
                }
                yield new SeparatedVariableDeclaration(declarations);
            }
            case "empty_statement" -> new EmptyStatement();
            case "compound_statement" -> {
                List<Node> statements = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("statements");
                for (JsonElement elem : array) {
                    statements.add(deserialize(elem.getAsJsonObject()));
                }
                CompoundStatement compound = new CompoundStatement(statements);
                if (json.has("scope_id") && !json.get("scope_id").isJsonNull()) {
                    // Полноценная таблица областей приходит только в source map; в самом дереве
                    // сохраняется лишь id, поэтому привязываем область-заглушку с этим id
                    compound.bindScope(new ScopeTableElement(json.get("scope_id").getAsLong(), null, compound));
                }
                yield compound;
            }
            case "expression_statement" -> new ExpressionStatement(
                    deserializeExpression(json.getAsJsonObject("expression"))
            );
            case "return_statement" -> {
                Expression expr = json.has("expression") && !json.get("expression").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("expression")) : null;
                yield expr != null ? new ReturnStatement(expr) : new ReturnStatement();
            }
            case "yield_statement" -> {
                Expression value = json.has("value") && !json.get("value").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("value")) : null;
                boolean delegated = json.has("delegated") && json.get("delegated").getAsBoolean();
                yield new YieldStatement(value, delegated);
            }
            case "delete_statement" -> new DeleteStatement(
                    deserializeExpression(json.getAsJsonObject("expr"))
            );

            // Control flow
            case "if_statement" -> {
                List<ConditionBranch> branches = new ArrayList<>();
                JsonArray branchesArray = json.getAsJsonArray("branches");
                for (JsonElement elem : branchesArray) {
                    branches.add((ConditionBranch) deserialize(elem.getAsJsonObject()));
                }
                Statement elseBranch = json.has("elseBranch") && !json.get("elseBranch").isJsonNull()
                        ? (Statement) deserialize(json.getAsJsonObject("elseBranch")) : null;
                yield new IfStatement(branches, elseBranch);
            }
            case "condition_branch" -> {
                Expression condition = json.has("condition") && !json.get("condition").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("condition")) : null;
                Statement body = (Statement) deserialize(json.getAsJsonObject("body"));
                yield new ConditionBranch(condition, body);
            }
            case "exception_catch_statement" -> {
                Statement body = (Statement) deserialize(json.getAsJsonObject("body"));
                List<CatchClause> catchClauses = new ArrayList<>();
                for (JsonElement elem : json.getAsJsonArray("catch_clauses")) {
                    catchClauses.add((CatchClause) deserialize(elem.getAsJsonObject()));
                }
                Statement elseBranch = json.has("elseBranch") && !json.get("elseBranch").isJsonNull()
                        ? (Statement) deserialize(json.getAsJsonObject("elseBranch")) : null;
                Statement finallyBranch = json.has("finallyBranch") && !json.get("finallyBranch").isJsonNull()
                        ? (Statement) deserialize(json.getAsJsonObject("finallyBranch")) : null;
                yield new ExceptionCatchStatement(
                        body, deserializeResources(json), catchClauses, elseBranch, finallyBranch);
            }
            case "scope_declaration_statement" -> {
                List<SimpleIdentifier> names = new ArrayList<>();
                for (JsonElement element : json.getAsJsonArray("names")) {
                    names.add((SimpleIdentifier) deserialize(element.getAsJsonObject()));
                }
                yield new ScopeDeclarationStatement(
                        parseEnum(ScopeDeclarationStatement.Kind.class, json.get("kind").getAsString()),
                        names);
            }
            case "resource_context_statement" -> {
                Statement body = (Statement) deserialize(json.getAsJsonObject("body"));
                yield new ResourceContextStatement(deserializeResources(json), body);
            }
            case "catch_clause" -> {
                List<Type> exceptionTypes = new ArrayList<>();
                for (JsonElement elem : json.getAsJsonArray("exception_types")) {
                    exceptionTypes.add((Type) deserialize(elem.getAsJsonObject()));
                }
                SimpleIdentifier name = json.has("name") && !json.get("name").isJsonNull()
                        ? (SimpleIdentifier) deserialize(json.getAsJsonObject("name")) : null;
                Statement body = (Statement) deserialize(json.getAsJsonObject("body"));
                yield new CatchClause(exceptionTypes, name, body);
            }
            case "raise_exception_statement" -> {
                Expression exception = json.has("exception") && !json.get("exception").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("exception")) : null;
                yield new RaiseExceptionStatement(exception);
            }
            case "switch_statement" -> {
                Expression targetExpr = deserializeExpression(json.getAsJsonObject("expression"));
                List<CaseBlock> cases = new ArrayList<>();
                JsonArray casesArray = json.getAsJsonArray("cases");
                for (JsonElement elem : casesArray) {
                    cases.add((CaseBlock) deserialize(elem.getAsJsonObject()));
                }
                DefaultCaseBlock defaultCase = json.has("default") && !json.get("default").isJsonNull()
                        ? (DefaultCaseBlock) deserialize(json.getAsJsonObject("default")) : null;
                yield new SwitchStatement(targetExpr, cases, defaultCase);
            }
            case "basic_case_block" -> new BasicCaseBlock(
                    deserializeMatchValues(json),
                    (Statement) deserialize(json.getAsJsonObject("body"))
            );
            case "default_case_block" -> new DefaultCaseBlock(
                    (Statement) deserialize(json.getAsJsonObject("body"))
            );
            case "fallthrough_case_block" -> new FallthroughCaseBlock(
                    deserializeMatchValues(json),
                    (Statement) deserialize(json.getAsJsonObject("body"))
            );

            // Loops
            case "while_loop" -> {
                var loop = new WhileLoop(
                    deserializeExpression(json.getAsJsonObject("condition")),
                    (Statement) deserialize(json.getAsJsonObject("body"))
                );
                applyLoopElseBranch(loop, json);
                applyLoopMetadata(loop, json);
                yield loop;
            }
            case "do_while_loop" -> {
                var loop = new DoWhileLoop(
                        deserializeExpression(json.getAsJsonObject("condition")),
                        (Statement) deserialize(json.getAsJsonObject("body"))
                );
                applyLoopElseBranch(loop, json);
                applyLoopMetadata(loop, json);
                yield loop;
            }
            case "general_for_loop" -> {
                Node initializer = json.has("initializer") && !json.get("initializer").isJsonNull()
                        ? deserialize(json.getAsJsonObject("initializer")) : null;
                Expression condition = json.has("condition") && !json.get("condition").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("condition")) : null;
                Expression update = json.has("update") && !json.get("update").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("update")) : null;
                Statement body = (Statement) deserialize(json.getAsJsonObject("body"));
                var loop = new GeneralForLoop(
                        initializer, condition, update, body);
                applyLoopElseBranch(loop, json);
                applyLoopMetadata(loop, json);
                yield loop;
            }
            case "range_for_loop" -> {
                var loop = new RangeForLoop(
                    (Range) deserialize(json.getAsJsonObject("range")),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("identifier")),
                    (Statement) deserialize(json.getAsJsonObject("body"))
                );
                applyLoopElseBranch(loop, json);
                applyLoopMetadata(loop, json);
                yield loop;
            }
            case "for_each_loop" -> {
                var loop = new ForEachLoop(
                    (VariableDeclaration) deserialize(json.getAsJsonObject("item")),
                    deserializeExpression(json.getAsJsonObject("container")),
                    (Statement) deserialize(json.getAsJsonObject("body"))
                );
                applyLoopElseBranch(loop, json);
                applyLoopMetadata(loop, json);
                yield loop;
            }
            case "infinite_loop" -> {
                var loop = new InfiniteLoop(
                    (Statement) deserialize(json.getAsJsonObject("body")),
                    parseEnum(LoopType.class, json.get("original_loop_type").getAsString())
                );
                applyLoopElseBranch(loop, json);
                applyLoopMetadata(loop, json);
                yield loop;
            }
            case "break_statement" -> {
                if (json.has("jump_destination")) {
                    yield new BreakStatement((JumpLabel) deserialize(json.getAsJsonObject("jump_destination")));
                }
                yield new BreakStatement();
            }
            case "continue_statement" -> {
                if (json.has("jump_destination")) {
                    yield new ContinueStatement((JumpLabel) deserialize(json.getAsJsonObject("jump_destination")));
                }
                yield new ContinueStatement();
            }
            case "goto_statement" -> new GotoStatement((JumpLabel)
                    deserialize(json.getAsJsonObject("jump_destination")));

            // Types
            case "int_type" -> {
                int size = json.has("size") ? json.get("size").getAsInt() : 32;
                boolean unsigned = json.has("unsigned") && json.get("unsigned").getAsBoolean();
                yield new IntType(size, unsigned);
            }
            case "float_type" -> {
                int size = json.has("size") ? json.get("size").getAsInt() : 32;
                yield new FloatType(size);
            }
            case "character_type" -> {
                int size = json.has("size") ? json.get("size").getAsInt() : 8;
                yield new CharacterType(size);
            }
            case "boolean_type" -> new BooleanType();
            case "string_type" -> {
                int charSize = json.has("char_size") ? json.get("char_size").getAsInt() : 8;
                boolean cStyle = json.has("c_style") && json.get("c_style").getAsBoolean();
                boolean immutable = json.has("immutable") && json.get("immutable").getAsBoolean();
                Expression maxLength = json.has("max_length") && !json.get("max_length").isJsonNull()
                        ? deserializeExpression(json.getAsJsonObject("max_length")) : null;
                yield new StringType(charSize, cStyle, immutable, maxLength);
            }
            case "pointer_type" -> new PointerType(
                    (Type) deserialize(json.getAsJsonObject("target_type"))
            );
            case "reference_type" -> new ReferenceType(
                    (Type) deserialize(json.getAsJsonObject("target_type"))
            );
            case "array_type" -> {
                JsonObject shapeJson = json.getAsJsonObject("shape");
                Shape shape = (Shape) deserialize(shapeJson);
                Type itemType = json.has("target_type") && !json.get("target_type").isJsonNull()
                        ? (Type) deserialize(json.getAsJsonObject("target_type"))
                        : new IntType();
                ArrayType arrayType = new ArrayType(itemType, shape.getDimensionCount(), shape.getDimensions());
                restoreId(arrayType.getShape(), shapeJson);
                yield arrayType;
            }
            case "list_type" -> new ListType(
                    (Type) deserialize(json.getAsJsonObject("target_type"))
            );
            case "unmodifiable_list_type" -> new UnmodifiableListType(
                    (Type) deserialize(json.getAsJsonObject("target_type"))
            );
            case "enum_type" -> new org.vstu.meaningtree.nodes.types.user.Enum(
                    (Identifier) deserialize(json.getAsJsonObject("name"))
            );
            case "set_type" -> new SetType(
                    (Type) deserialize(json.getAsJsonObject("target_type"))
            );
            case "plain_collection_type" -> new PlainCollectionType(
                    (Type) deserialize(json.getAsJsonObject("target_type"))
            );
            case "dictionary_type", "ordered_dictionary_type" -> new OrderedDictionaryType(
                    (Type) deserialize(json.getAsJsonObject("key_type")),
                    (Type) deserialize(json.getAsJsonObject("value_type"))
            );
            case "unordered_dictionary_type" -> new UnorderedDictionaryType(
                    (Type) deserialize(json.getAsJsonObject("key_type")),
                    (Type) deserialize(json.getAsJsonObject("value_type"))
            );
            case "interface", "interface_type" -> new org.vstu.meaningtree.nodes.types.user.Interface(
                    (Identifier) deserialize(json.getAsJsonObject("name"))
            );
            case "user_type", "class", "class_type", "structure", "enum" -> new org.vstu.meaningtree.nodes.types.user.Class(
                    (Identifier) deserialize(json.getAsJsonObject("name"))
            );
            case "structure_type" -> new org.vstu.meaningtree.nodes.types.user.Structure(
                    (Identifier) deserialize(json.getAsJsonObject("name"))
            );
            case "generic_user_type", "generic_class", "generic_class_type", "generic_structure", "generic_structure_type", "generic_interface" -> {
                Identifier name = (Identifier) deserialize(json.getAsJsonObject("name"));
                List<Type> templates = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("templates");
                for (JsonElement elem : array) {
                    templates.add((Type) deserialize(elem.getAsJsonObject()));
                }
                if (type.equals("generic_class_type") || type.equals("generic_class")) {
                    yield new org.vstu.meaningtree.nodes.types.user.GenericClass(name, templates.toArray(new Type[0]));
                }
                if (type.equals("generic_structure_type") || type.equals("generic_structure")) {
                    yield new org.vstu.meaningtree.nodes.types.user.GenericStructure(name, templates.toArray(new Type[0]));
                }
                if (type.equals("generic_interface")) {
                    yield new GenericInterface(name, templates.toArray(new Type[0]));
                }
                yield new GenericUserType(name, templates.toArray(new Type[0]));
            }
            case "literal_type" -> new LiteralType(
                    (Literal) deserialize(json.getAsJsonObject("literal"))
            );
            case "type_alternatives" -> {
                List<Type> alternatives = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("alternatives");
                for (JsonElement elem : array) {
                    alternatives.add((Type) deserialize(elem.getAsJsonObject()));
                }
                yield new TypeAlternatives(alternatives);
            }
            case "tuple_type" -> {
                List<Type> elements = new ArrayList<>();
                JsonArray array = json.getAsJsonArray("elements");
                for (JsonElement elem : array) {
                    elements.add((Type) deserialize(elem.getAsJsonObject()));
                }
                yield new TupleType(elements);
            }
            case "array_new_expression" -> {
                Type targetType = (Type) deserialize(json.getAsJsonObject("target_type"));
                Shape shape = (Shape) deserialize(json.getAsJsonObject("shape"));
                ArrayInitializer initializer = json.has("initializer") && !json.get("initializer").isJsonNull()
                        ? (ArrayInitializer) deserialize(json.getAsJsonObject("initializer"))
                        : null;
                yield restoreStackAllocation(new ArrayNewExpression(targetType, shape, initializer), json);
            }
            case "string_format" -> {
                Expression template = deserializeExpression(json.getAsJsonObject("template"));
                List<Expression> substitutions = deserializeExpressionList(json.getAsJsonArray("substitutions"));
                yield new StringFormat(template, substitutions.toArray(new Expression[0]));
            }
            case "dictionary_literal" -> {
                SequencedMap<Expression, Expression> content = new LinkedHashMap<>();
                for (JsonElement elem : json.getAsJsonArray("entries")) {
                    JsonObject pair = elem.getAsJsonObject();
                    content.put(
                            deserializeExpression(pair.getAsJsonObject("key")),
                            deserializeExpression(pair.getAsJsonObject("value"))
                    );
                }
                DictionaryLiteral literal = new DictionaryLiteral(content);
                if (json.has("key_type_hint") && !json.get("key_type_hint").isJsonNull()) {
                    literal.setKeyTypeHint((Type) deserialize(json.getAsJsonObject("key_type_hint")));
                }
                if (json.has("value_type_hint") && !json.get("value_type_hint").isJsonNull()) {
                    literal.setValueTypeHint((Type) deserialize(json.getAsJsonObject("value_type_hint")));
                }
                yield literal;
            }
            case "include" -> new Include(
                    (StringLiteral) deserialize(json.getAsJsonObject("file_name")),
                    parseEnum(Include.IncludeType.class, json.get("include_type").getAsString())
            );
            case "shape" -> {
                int dimensionCount = json.get("dimension_count").getAsInt();
                List<Expression> dimensions = deserializeExpressionList(json.getAsJsonArray("dimensions"));
                yield new Shape(dimensionCount, dimensions);
            }
            case "no_return" -> new NoReturn();
            case "unknown_type" -> new UnknownType();
            case "object_type" -> new ObjectType();
            case "type" -> new Type() {
            }; // Anonymous type

            // Declarations
            case "annotation" -> {
                Expression function = deserializeExpression(json.getAsJsonObject("function"));
                List<Expression> args = deserializeExpressionList(json.getAsJsonArray("arguments"));
                yield new Annotation(function, args.toArray(new Expression[0]));
            }
            case "inheritance_specifier" -> new InheritanceSpecifier(
                    (Type) deserialize(json.getAsJsonObject("parent_type")),
                    json.has("is_virtual") && json.get("is_virtual").getAsBoolean());
            case "class_declaration", "structure_declaration", "interface_declaration" -> {
                List<DeclarationModifier> modifiers = deserializeModifiers(json.getAsJsonArray("modifiers"));
                Identifier name = (Identifier) deserialize(json.getAsJsonObject("name"));
                List<InheritanceSpecifier> parents = new ArrayList<>();
                if (json.has("parents")) {
                    JsonArray array = json.getAsJsonArray("parents");
                    for (JsonElement elem : array) {
                        JsonObject parent = elem.getAsJsonObject();
                        if (parent.get("type").getAsString().equals("inheritance_specifier")) {
                            parents.add((InheritanceSpecifier) deserialize(parent));
                        } else {
                            reserveLegacyNodeIds();
                            parents.add(new InheritanceSpecifier((Type) deserialize(parent),
                                    parent.has("is_virtual") && parent.get("is_virtual").getAsBoolean()));
                        }
                    }
                }
                List<Type> typeParams = new ArrayList<>();
                if (json.has("generic_type_params")) {
                    JsonArray array = json.getAsJsonArray("generic_type_params");
                    for (JsonElement elem : array) {
                        typeParams.add((Type) deserialize(elem.getAsJsonObject()));
                    }
                }
                UserType typeNode = json.has("type_node") && !json.get("type_node").isJsonNull()
                        ? (UserType) deserialize(json.getAsJsonObject("type_node"))
                        : null;
                if (type.equals("structure_declaration")) {
                    yield typeNode == null
                            ? new StructureDeclaration(modifiers, name, typeParams, parents)
                            : StructureDeclaration.withTypeNode(modifiers, name, typeParams, typeNode, parents);
                } else if (type.equals("interface_declaration")) {
                    yield typeNode == null
                            ? new InterfaceDeclaration(modifiers, name, typeParams, parents)
                            : InterfaceDeclaration.withTypeNode(modifiers, name, typeParams, typeNode, parents);
                }
                yield typeNode == null
                        ? new ClassDeclaration(modifiers, name, typeParams, parents)
                        : ClassDeclaration.withTypeNode(modifiers, name, typeParams, typeNode, parents);
            }
            case "enum_declaration" -> {
                List<DeclarationModifier> modifiers = deserializeModifiers(json.getAsJsonArray("modifiers"));
                Identifier name = (Identifier) deserialize(json.getAsJsonObject("name"));
                List<EnumConstantDeclaration> constants = new ArrayList<>();
                for (JsonElement elem : json.getAsJsonArray("constants")) {
                    JsonObject constant = elem.getAsJsonObject();
                    constants.add(constant.has("type")
                            ? (EnumConstantDeclaration) deserialize(constant)
                            : deserializeLegacyEnumConstant(constant));
                }
                boolean scoped = !json.has("scoped") || json.get("scoped").getAsBoolean();
                org.vstu.meaningtree.nodes.types.user.Enum typeNode = json.has("type_node") && !json.get("type_node").isJsonNull()
                        ? (org.vstu.meaningtree.nodes.types.user.Enum) deserialize(json.getAsJsonObject("type_node"))
                        : null;
                EnumDeclaration declaration = typeNode == null
                        ? new EnumDeclaration(modifiers, name, constants, scoped)
                        : EnumDeclaration.withTypeNode(modifiers, name, constants, scoped, typeNode);
                declaration.setAnnotations(deserializeAnnotations(json.getAsJsonArray("annotations")));
                yield declaration;
            }
            case "enum_constant_declaration" -> {
                EnumConstantDeclaration constant = new EnumConstantDeclaration(
                        (Identifier) deserialize(json.getAsJsonObject("name")),
                        deserializeNullableExpression(json, "value"));
                constant.setModifiers(deserializeModifiers(json.getAsJsonArray("modifiers")));
                constant.setAnnotations(deserializeAnnotations(json.getAsJsonArray("annotations")));
                yield constant;
            }
            case "function_declaration" -> {
                Identifier name = (Identifier) deserialize(json.getAsJsonObject("name"));
                Type returnType = (Type) deserialize(json.getAsJsonObject("return_type"));
                List<Annotation> annotations = deserializeAnnotations(json.getAsJsonArray("annotations"));
                List<DeclarationArgument> arguments = deserializeDeclarationArguments(json.getAsJsonArray("arguments"));
                yield new FunctionDeclaration(name, returnType, annotations, arguments);
            }
            case "method_declaration", "object_constructor_declaration", "object_destructor_declaration" -> {
                JsonObject ownerReference = getNodeReference(json, "owner_ref", "owner");
                UserType owner = ownerReference != null
                        ? (UserType) deserialize(ownerReference)
                        : null;
                Identifier name = (Identifier) deserialize(json.getAsJsonObject("name"));
                List<Annotation> annotations = deserializeAnnotations(json.getAsJsonArray("annotations"));
                List<DeclarationModifier> modifiers = deserializeModifiers(json.getAsJsonArray("modifiers"));
                List<DeclarationArgument> arguments = deserializeDeclarationArguments(json.getAsJsonArray("arguments"));

                MethodDeclaration declaration;
                if ("object_constructor_declaration".equals(type)) {
                    declaration = new ObjectConstructorDeclaration(owner, name, annotations, modifiers, arguments);
                } else if ("object_destructor_declaration".equals(type)) {
                    declaration = new ObjectDestructorDeclaration(owner, name, annotations, modifiers);
                } else {
                    Type returnType = (Type) deserialize(json.getAsJsonObject("return_type"));
                    declaration = new MethodDeclaration(owner, name, returnType, annotations, modifiers, arguments);
                }
                if (json.has("property_accessor") && !json.get("property_accessor").isJsonNull()) {
                    declaration.setPropertyAccessor((PropertyAccessor) deserialize(
                            json.getAsJsonObject("property_accessor")));
                }
                yield declaration;
            }

            case "property_accessor" -> new PropertyAccessor(
                    parseEnum(AccessorKind.class, json.get("kind").getAsString()),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("property_name")),
                    json.get("property_definition").getAsBoolean(),
                    json.get("annotation_index").getAsInt()
            );

            case "declaration_argument" -> deserializeDeclarationArgument(json);
            case "definition_argument" -> {
                Expression initial = deserializeExpression(json.getAsJsonObject("initial"));
                if (json.has("is_list_unpacking") && json.get("is_list_unpacking").getAsBoolean()) {
                    yield DefinitionArgument.listUnpacking(initial);
                }
                if (json.has("is_dict_unpacking") && json.get("is_dict_unpacking").getAsBoolean()) {
                    yield DefinitionArgument.dictUnpacking(initial);
                }
                yield new DefinitionArgument(deserializeArgumentName(json), initial);
            }

            // Definitions
            case "class_definition" -> new ClassDefinition(
                    (ClassDeclaration) deserialize(json.getAsJsonObject("declaration")),
                    (CompoundStatement) deserialize(json.getAsJsonObject("body"))
            );
            case "interface_definition" -> new InterfaceDefinition(
                    (InterfaceDeclaration) deserialize(json.getAsJsonObject("declaration")),
                    (CompoundStatement) deserialize(json.getAsJsonObject("body"))
            );
            case "iterator_definition" -> new IteratorDefinition(
                    (ClassDeclaration) deserialize(json.getAsJsonObject("declaration")),
                    (CompoundStatement) deserialize(json.getAsJsonObject("body")),
                    (Type) deserialize(json.getAsJsonObject("element_type")),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("has_next_method")),
                    (SimpleIdentifier) deserialize(json.getAsJsonObject("next_method"))
            );
            case "generator_definition" -> new GeneratorDefinition(
                    (FunctionDeclaration) deserialize(json.getAsJsonObject("declaration")),
                    (CompoundStatement) deserialize(json.getAsJsonObject("body"))
            );
            case "function_definition" -> new FunctionDefinition(
                    (FunctionDeclaration) deserialize(json.getAsJsonObject("declaration")),
                    (CompoundStatement) deserialize(json.getAsJsonObject("body"))
            );
            case "method_definition" -> new MethodDefinition(
                    (MethodDeclaration) deserialize(json.getAsJsonObject("declaration")),
                    (CompoundStatement) deserialize(json.getAsJsonObject("body"))
            );
            case "object_constructor_definition" -> {
                JsonObject declarationJson = json.getAsJsonObject("declaration");
                ObjectConstructorDeclaration decl = (ObjectConstructorDeclaration) deserialize(declarationJson);
                CompoundStatement body = (CompoundStatement) deserialize(json.getAsJsonObject("body"));
                ObjectConstructorDefinition definition = new ObjectConstructorDefinition(
                        decl.getOwner(), decl.getName(), decl.getAnnotations(),
                        decl.getModifiers(), decl.getArguments(), body
                );
                restoreId(definition.getDeclaration(), declarationJson);
                definition.getDeclaration().setPropertyAccessor(decl.getPropertyAccessor());
                restoreParentDeclaration(definition.getDeclaration(), declarationJson);
                yield definition;
            }
            case "object_destructor_definition" -> {
                JsonObject declarationJson = json.getAsJsonObject("declaration");
                ObjectDestructorDeclaration decl = (ObjectDestructorDeclaration) deserialize(declarationJson);
                CompoundStatement body = (CompoundStatement) deserialize(json.getAsJsonObject("body"));
                ObjectDestructorDefinition definition = new ObjectDestructorDefinition(
                        decl.getOwner(), decl.getName(), decl.getAnnotations(),
                        decl.getModifiers(), body
                );
                restoreId(definition.getDeclaration(), declarationJson);
                definition.getDeclaration().setPropertyAccessor(decl.getPropertyAccessor());
                restoreParentDeclaration(definition.getDeclaration(), declarationJson);
                yield definition;
            }
            case "structure_definition" -> new StructureDefinition(
                    (ClassDeclaration) deserialize(json.getAsJsonObject("declaration")),
                    (CompoundStatement) deserialize(json.getAsJsonObject("body"))
            );

            // Other
            case "program_entry_point" -> {
                List<Node> body = new ArrayList<>();
                JsonArray bodyArray = json.getAsJsonArray("body");
                for (JsonElement elem : bodyArray) {
                    body.add(deserialize(elem.getAsJsonObject()));
                }
                ClassDefinition mainClass = (ClassDefinition) resolveEntryPointReference(
                        json, "main_class_id", "main_class_ref", "main_class");
                Node entryPoint = resolveEntryPointReference(
                        json, "entry_point_node_id", "entry_point_node_ref", "entry_point_node");
                yield new ProgramEntryPoint(body, mainClass, entryPoint);
            }
            case "comment" -> deserializeComment(json);

            default -> throw new MeaningTreeSerializationException("Unknown node type: " + type);
        };
    }

    /* -----------------------------
    |    Node deserialization helpers |
    ------------------------------ */

    /**
     * Ресурсы записаны обычными узлами — объявлением переменной или выражением, — поэтому
     * восстанавливаются общим {@code deserialize}, а не отдельной веткой на каждый вид.
     */
    private List<Node> deserializeResources(JsonObject json) {
        if (!json.has("resources") || json.get("resources").isJsonNull()) {
            return List.of();
        }
        List<Node> resources = new ArrayList<>();
        for (JsonElement elem : json.getAsJsonArray("resources")) {
            resources.add(deserialize(elem.getAsJsonObject()));
        }
        return resources;
    }

    private Expression deserializeExpression(JsonObject json) {
        return (Expression) deserialize(json);
    }

    /** Ветка с одним значением хранит его в {@code match_value}, с несколькими — в {@code match_values}. */
    private List<Expression> deserializeMatchValues(JsonObject caseBlock) {
        if (caseBlock.has("match_values")) {
            return deserializeExpressionList(caseBlock.getAsJsonArray("match_values"));
        }
        return List.of(deserializeExpression(caseBlock.getAsJsonObject("match_value")));
    }

    private NewExpression restoreStackAllocation(NewExpression expression, JsonObject json) {
        if (json.has("is_stack_allocated")) {
            expression.setStackAllocated(json.get("is_stack_allocated").getAsBoolean());
        }
        return expression;
    }

    private List<Expression> deserializeExpressionList(JsonArray array) {
        List<Expression> list = new ArrayList<>();
        for (JsonElement elem : array) {
            list.add(elem.isJsonNull() ? null : deserializeExpression(elem.getAsJsonObject()));
        }
        return list;
    }

    private List<DeclarationModifier> deserializeModifiers(JsonArray array) {
        List<DeclarationModifier> modifiers = new ArrayList<>();
        for (JsonElement elem : array) {
            modifiers.add(parseEnum(DeclarationModifier.class, elem.getAsString()));
        }
        return modifiers;
    }

    private List<Annotation> deserializeAnnotations(JsonArray array) {
        List<Annotation> annotations = new ArrayList<>();
        for (JsonElement elem : array) {
            annotations.add((Annotation) deserialize(elem.getAsJsonObject()));
        }
        return annotations;
    }

    private List<DeclarationArgument> deserializeDeclarationArguments(JsonArray array) {
        List<DeclarationArgument> arguments = new ArrayList<>();
        for (JsonElement elem : array) {
            arguments.add(deserializeDeclarationArgument(elem.getAsJsonObject()));
        }
        return arguments;
    }

    private DeclarationArgument deserializeDeclarationArgument(JsonObject json) {
        Type type = (Type) deserialize(json.getAsJsonObject("target_type"));
        SimpleIdentifier name = deserializeArgumentName(json);
        Expression initial = deserializeNullableExpression(json, "initial");

        DeclarationArgument argument;
        if (json.has("is_list_unpacking") && json.get("is_list_unpacking").getAsBoolean()) {
            argument = DeclarationArgument.listUnpacking(type, name);
        } else if (json.has("is_dict_unpacking") && json.get("is_dict_unpacking").getAsBoolean()) {
            argument = DeclarationArgument.dictUnpacking(type, name);
        } else {
            argument = new DeclarationArgument(type, name, initial);
        }
        if (json.has("modifiers")) argument.setModifiers(deserializeModifiers(json.getAsJsonArray("modifiers")));
        return restoreId(argument, json);
    }

    private List<VariableDeclarator> deserializeVariableDeclarators(JsonArray array) {
        List<VariableDeclarator> declarators = new ArrayList<>();
        for (JsonElement elem : array) {
            JsonObject declJson = elem.getAsJsonObject();
            SimpleIdentifier identifier = (SimpleIdentifier) deserialize(declJson.getAsJsonObject("identifier"));
            Expression rvalue = declJson.has("rvalue") && !declJson.get("rvalue").isJsonNull()
                    ? deserializeExpression(declJson.getAsJsonObject("rvalue")) : null;
            VariableDeclarator declarator = restoreId(new VariableDeclarator(identifier, rvalue), declJson);
            if (declJson.has("real_type") && !declJson.get("real_type").isJsonNull()) {
                declarator.setRealType((Type) deserialize(declJson.getAsJsonObject("real_type")));
            }
            if (declJson.has("is_effectively_constant") && !declJson.get("is_effectively_constant").isJsonNull()) {
                declarator.setEffectivelyConstant(declJson.get("is_effectively_constant").getAsBoolean());
            }
            declarators.add(declarator);
        }
        return declarators;
    }

    private VariableDeclaration deserializeVariableDeclaration(JsonObject json) {
        Type varType = (Type) deserialize(json.getAsJsonObject("var_type"));
        List<VariableDeclarator> declarators = deserializeVariableDeclarators(json.getAsJsonArray("declarators"));
        VariableDeclaration declaration = new VariableDeclaration(varType, declarators);
        if (json.has("modifiers")) declaration.setModifiers(deserializeModifiers(json.getAsJsonArray("modifiers")));
        return declaration;
    }

    private void applyLoopMetadata(Loop loop, JsonObject json) {
        if (json.has("iteration_estimate") && !json.get("iteration_estimate").isJsonNull()) {
            loop.setIterationEstimate(deserializeLoopIterationEstimate(json.getAsJsonObject("iteration_estimate")));
        }
    }

    /** elseBranch is a real child node (Python's loop else-clause), not analysis metadata. */
    private void applyLoopElseBranch(Loop loop, JsonObject json) {
        if (json.has("elseBranch") && !json.get("elseBranch").isJsonNull()) {
            loop.setElseBranch((Statement) deserialize(json.getAsJsonObject("elseBranch")));
        }
    }

    private ImportResolverMetadata deserializeImportResolverMetadata(JsonObject json) {
        ImportResolverMetadata.ImportKind kind =
                parseEnum(ImportResolverMetadata.ImportKind.class, json.get("kind").getAsString());
        Optional<Path> resolvedFile = json.has("resolved_file") && !json.get("resolved_file").isJsonNull()
                ? Optional.of(Path.of(json.get("resolved_file").getAsString()))
                : Optional.empty();
        return new ImportResolverMetadata(kind, resolvedFile);
    }

    private LoopIterationEstimate deserializeLoopIterationEstimate(JsonObject json) {
        LoopIterationCount kind = parseEnum(LoopIterationCount.class, json.get("kind").getAsString());
        OptionalLong exactIterations = json.has("exact_iterations") && !json.get("exact_iterations").isJsonNull()
                ? OptionalLong.of(json.get("exact_iterations").getAsLong())
                : OptionalLong.empty();
        boolean reliable = json.has("reliable") && json.get("reliable").getAsBoolean();
        Range.Direction direction = json.has("direction") && !json.get("direction").isJsonNull()
                ? parseEnum(Range.Direction.class, json.get("direction").getAsString())
                : Range.Direction.UNKNOWN;
        return new LoopIterationEstimate(kind, exactIterations, reliable, direction);
    }

    private ExpressionValueEstimate<Object> deserializeExpressionValueEstimate(JsonObject json) {
        Optional<Object> exactValue = json.has("exact_value") && !json.get("exact_value").isJsonNull()
                ? Optional.of(deserializeEstimateValue(json.get("exact_value")))
                : Optional.empty();
        LinkedHashSet<Object> possibleValues = new LinkedHashSet<>();
        if (json.has("possible_values") && !json.get("possible_values").isJsonNull()) {
            for (JsonElement element : json.getAsJsonArray("possible_values")) {
                possibleValues.add(deserializeEstimateValue(element));
            }
        }
        boolean reliable = json.has("reliable") && json.get("reliable").getAsBoolean();
        return new ExpressionValueEstimate<>(exactValue, possibleValues, reliable);
    }

    private Object deserializeEstimateValue(JsonElement json) {
        if (json == null || json.isJsonNull()) {
            return null;
        }
        JsonPrimitive primitive = json.getAsJsonPrimitive();
        if (primitive.isBoolean()) {
            return primitive.getAsBoolean();
        }
        if (primitive.isString()) {
            return primitive.getAsString();
        }
        if (primitive.isNumber()) {
            String number = primitive.getAsString();
            if (number.contains(".") || number.contains("e") || number.contains("E")) {
                return primitive.getAsDouble();
            }
            return primitive.getAsLong();
        }
        throw new MeaningTreeSerializationException("Unsupported expression estimate value: " + json);
    }

    private Comprehension.ComprehensionItem deserializeComprehensionItem(JsonObject json) {
        String type = json.get("type").getAsString();
        if ("key_value_pair".equals(type)) {
            return (KeyValuePair) deserialize(json);
        } else if ("list_comprehension_item".equals(type)) {
            Expression expr = deserializeExpression(json.getAsJsonObject("expression"));
            return new Comprehension.ListItem(expr);
        } else if ("set_comprehension_item".equals(type)) {
            Expression expr = deserializeExpression(json.getAsJsonObject("expression"));
            return new Comprehension.SetItem(expr);
        }
        throw new MeaningTreeSerializationException("Unknown comprehension item type: " + type);
    }

    private IntegerLiteral deserializeIntegerLiteral(JsonObject json) {
        long value = json.get("value").getAsLong();
        IntegerLiteral.Representation repr = json.has("repr") && !json.get("repr").isJsonNull()
                ? IntegerLiteral.Representation.valueOf(json.get("repr").getAsString())
                : IntegerLiteral.Representation.DECIMAL;
        boolean isLong = json.has("is_long") && json.get("is_long").getAsBoolean();
        boolean isUnsigned = json.has("is_unsigned") && json.get("is_unsigned").getAsBoolean();

        String prefix = switch (repr) {
            case BINARY -> "0b";
            case OCTAL -> "0o";
            case HEX -> "0x";
            case DECIMAL -> "";
        };
        int base = switch (repr) {
            case BINARY -> 2;
            case OCTAL -> 8;
            case HEX -> 16;
            case DECIMAL -> 10;
        };
        String digits = Long.toString(value, base).toUpperCase();
        String sign = "";
        if (digits.startsWith("-")) {
            sign = "-";
            digits = digits.substring(1);
        }
        // parseValue перечитывает модификаторы из строки и перетирает аргументы конструктора,
        // поэтому суффиксы добавляем прямо в литерал
        String suffix = (isLong ? "l" : "") + (isUnsigned ? "u" : "");
        return new IntegerLiteral(sign + prefix + digits + suffix, isLong, isUnsigned);
    }

    private AugmentedAssignmentOperator deserializeAugmentedOperator(JsonObject json) {
        if (!json.has("augmented_operator") || json.get("augmented_operator").isJsonNull()) {
            return AugmentedAssignmentOperator.NONE;
        }
        AugmentedAssignmentOperator operator =
                parseEnum(AugmentedAssignmentOperator.class, json.get("augmented_operator").getAsString());
        return operator == null ? AugmentedAssignmentOperator.NONE : operator;
    }

    private Expression deserializeNullableExpression(JsonObject json, String fieldName) {
        return json.has(fieldName) && !json.get(fieldName).isJsonNull()
                ? deserializeExpression(json.getAsJsonObject(fieldName))
                : null;
    }

    private EnumConstantDeclaration deserializeLegacyEnumConstant(JsonObject json) {
        reserveLegacyNodeIds();
        Identifier name = (Identifier) deserialize(json.getAsJsonObject("name"));
        return new EnumConstantDeclaration(name, deserializeNullableExpression(json, "value")).remap(name);
    }

    private void reserveLegacyNodeIds() {
        // The old format omitted nodes, so reserve IDs of all original nodes before adding new ones.
        if (!legacyNodeIdsReserved) {
            Node.advanceIdCounter(maxSerializedId(serializedRoot));
            legacyNodeIdsReserved = true;
        }
    }

    private static long maxSerializedId(JsonElement json) {
        long maximum = 0;
        if (json.isJsonObject()) {
            JsonObject object = json.getAsJsonObject();
            for (String idFieldName : List.of("id", "name_id")) {
                if (object.has(idFieldName) && object.get(idFieldName).isJsonPrimitive()
                        && object.getAsJsonPrimitive(idFieldName).isNumber()) {
                    maximum = Math.max(maximum, object.get(idFieldName).getAsLong());
                }
            }
            for (JsonElement value : object.asMap().values()) {
                maximum = Math.max(maximum, maxSerializedId(value));
            }
        } else if (json.isJsonArray()) {
            for (JsonElement value : json.getAsJsonArray()) {
                maximum = Math.max(maximum, maxSerializedId(value));
            }
        }
        return maximum;
    }

    private <T extends PlainCollectionLiteral> T withTypeHint(T literal, JsonObject json) {
        if (json.has("type_hint") && !json.get("type_hint").isJsonNull()) {
            literal.setTypeHint((Type) deserialize(json.getAsJsonObject("type_hint")));
        }
        return literal;
    }

    /**
     * Восстанавливает исходный ast id у узлов, которые собираются в обход {@link #deserialize},
     * — иначе они получают новые id и ссылки из source map перестают на них указывать.
     */
    private <T extends Node> T restoreId(T node, JsonObject json) {
        if (json.has("id") && !json.get("id").isJsonNull()) {
            try {
                idField.setAccessible(true);
                idField.set(node, json.get("id").getAsLong());
                idField.setAccessible(false);
            } catch (IllegalAccessException ignored) { }
            nodeCache.put(json.get("id").getAsLong(), node);
        }
        return node;
    }

    /**
     * Имя аргумента передаётся строкой, а не узлом; id идентификатора едет рядом отдельным полем,
     * чтобы ссылки source map на него оставались валидными.
     */
    private SimpleIdentifier deserializeArgumentName(JsonObject json) {
        if (!json.has("name") || json.get("name").isJsonNull()) {
            return null;
        }
        SimpleIdentifier name = new SimpleIdentifier(json.get("name").getAsString());
        if (json.has("name_id") && !json.get("name_id").isJsonNull()) {
            try {
                idField.setAccessible(true);
                idField.set(name, json.get("name_id").getAsLong());
                idField.setAccessible(false);
            } catch (IllegalAccessException ignored) { }
            nodeCache.put(json.get("name_id").getAsLong(), name);
        }
        return name;
    }

    @SuppressWarnings("unchecked")
    private void restoreParentDeclaration(Node node, JsonObject json) {
        if (!(node instanceof NestedDeclaration<?> nested)) {
            return;
        }
        JsonElement parentId = json.get("parent_decl_id");
        if (parentId == null || parentId.isJsonNull()) {
            return;
        }
        if (nodeCache.get(parentId.getAsLong()) instanceof Declaration parent) {
            ((NestedDeclaration<Declaration>) nested).setParentDeclaration(parent);
        }
    }

    private void registerPendingOverriddenFrom(Node node, JsonObject json) {
        if (!(node instanceof MethodDeclaration method)) {
            return;
        }
        List<Long> ids = new ArrayList<>();
        JsonElement overriddenFromIds = json.get("overridden_from_ids");
        if (overriddenFromIds != null && overriddenFromIds.isJsonArray()) {
            overriddenFromIds.getAsJsonArray().forEach(id -> ids.add(id.getAsLong()));
        } else {
            // Деревья, записанные до появления множественной связи, несут один id.
            JsonElement single = json.get("overridden_from_id");
            if (single != null && !single.isJsonNull()) {
                ids.add(single.getAsLong());
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        pendingOverriddenFrom.put(method, ids);
    }

    /**
     * Разрешает {@code overridden_from_id}, отложенные до завершения разбора всего дерева
     * (см. {@link #pendingOverriddenFrom}). Предки, которых не оказалось в {@link #nodeCache},
     * в список не попадают — так же, как делает {@link #restoreParentDeclaration}.
     */
    private void flushPendingOverriddenFrom() {
        if (pendingOverriddenFrom.isEmpty()) {
            return;
        }
        for (Map.Entry<MethodDeclaration, List<Long>> entry : pendingOverriddenFrom.entrySet()) {
            List<MethodDeclaration> ancestors = entry.getValue().stream()
                    .map(nodeCache::get)
                    .filter(MethodDeclaration.class::isInstance)
                    .map(MethodDeclaration.class::cast)
                    .toList();
            entry.getKey().setOverriddenFrom(ancestors);
        }
        pendingOverriddenFrom.clear();
    }

    private void registerPendingResolvedDeclaration(Node node, JsonObject json) {
        if (!(node instanceof Callable call)) {
            return;
        }
        JsonElement resolvedId = json.get("resolved_declaration_id");
        if (resolvedId == null || resolvedId.isJsonNull()) {
            if (json.has("resolution_issue") && !json.get("resolution_issue").isJsonNull()) {
                call.setResolution(CallResolution.Unresolved.valueOf(
                        json.get("resolution_issue").getAsString()));
            }
            return;
        }
        pendingResolvedDeclarations.put(call, resolvedId.getAsLong());
    }

    /**
     * Разрешает {@code resolved_declaration_id} после разбора всего дерева. Если объявление так
     * и не появилось в {@link #nodeCache} — например, сериализовалось только поддерево вызова, —
     * ссылка остаётся {@code null}: это то же состояние «не определено», в котором вызов
     * оказывается при неоднозначном разрешении.
     */
    private void flushPendingResolvedDeclarations() {
        if (pendingResolvedDeclarations.isEmpty()) {
            return;
        }
        for (Map.Entry<Callable, Long> entry : pendingResolvedDeclarations.entrySet()) {
            if (nodeCache.get(entry.getValue()) instanceof FunctionDeclaration declaration) {
                entry.getKey().setResolution(new CallResolution.Resolved(declaration));
            }
        }
        pendingResolvedDeclarations.clear();
    }

    /**
     * Разрешает ссылку точки входа: сначала по id уже разобранного узла, иначе — по вложенной
     * копии узла, которую сериализатор кладёт рядом, если узел не входит в body.
     */
    private Node resolveEntryPointReference(JsonObject json, String idField, String... nodeFields) {
        if (json.has(idField) && !json.get(idField).isJsonNull()) {
            Node cached = nodeCache.get(json.get(idField).getAsLong());
            if (cached != null) {
                return cached;
            }
        }
        for (String nodeField : nodeFields) {
            if (json.has(nodeField) && !json.get(nodeField).isJsonNull()) {
                return deserialize(json.getAsJsonObject(nodeField));
            }
        }
        return null;
    }

    /**
     * Читает встроенную Node-ссылку, предпочитая текущее имя с {@code _ref}, но принимая
     * прежнее имя для обратной совместимости с уже сохранёнными деревьями.
     */
    @Nullable
    private JsonObject getNodeReference(JsonObject json, String field, String legacyField) {
        for (String candidate : List.of(field, legacyField)) {
            if (json.has(candidate) && !json.get(candidate).isJsonNull()) {
                return json.getAsJsonObject(candidate);
            }
        }
        return null;
    }

    private Label deserializeLabel(JsonObject json) {
        short id = json.get("id").getAsShort();
        boolean stealth = json.has("stealth") && json.get("stealth").getAsBoolean();

        if (!json.has("attr") || json.get("attr").isJsonNull()) {
            Label label = new Label(id);
            return stealth ? label.setStealth() : label;
        }

        JsonElement el = json.get("attr");
        Object attr;

        if (el.isJsonPrimitive()) {
            JsonPrimitive p = el.getAsJsonPrimitive();

            if (p.isBoolean()) {
                attr = p.getAsBoolean();
            } else if (p.isNumber()) {
                // стратегия: всегда Number
                attr = p.getAsNumber();
            } else if (p.isString()) {
                attr = p.getAsString();
            } else {
                throw new MeaningTreeSerializationException("Unsupported primitive type");
            }

        } else if (el.isJsonArray()) {
            attr = deserializeLabelArrayAttribute(el.getAsJsonArray());
        } else {
            // JsonObject
            attr = el;
        }

        Label label = new Label(id, attr);
        return stealth ? label.setStealth() : label;
    }

    /**
     * Восстанавливает массивный атрибут метки. Тип элемента в JSON не хранится, поэтому он
     * выводится по содержимому: целые числа дают {@code int[]} (или {@code long[]}, если значение
     * не помещается в int), дробные — {@code double[]}, логические — {@code Boolean[]},
     * строки — {@code String[]}. Так метки вроде {@link Label#BYTEPOS_ANNOTATED} возвращаются
     * пригодными для {@code attributeAsIntArray()}, а не как сырой {@code JsonArray}.
     */
    private Object deserializeLabelArrayAttribute(JsonArray array) {
        if (array.isEmpty()) {
            return new int[0];
        }

        boolean allNumbers = true;
        boolean allIntegral = true;
        boolean fitsInt = true;
        boolean allBooleans = true;
        boolean allStrings = true;

        for (JsonElement element : array) {
            if (!element.isJsonPrimitive()) {
                return array;
            }
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            allNumbers &= primitive.isNumber();
            allBooleans &= primitive.isBoolean();
            allStrings &= primitive.isString();
            if (primitive.isNumber()) {
                double value = primitive.getAsDouble();
                boolean integral = value == Math.rint(value) && !Double.isInfinite(value);
                allIntegral &= integral;
                fitsInt &= integral && value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
            }
        }

        if (allNumbers && allIntegral) {
            if (fitsInt) {
                int[] result = new int[array.size()];
                for (int i = 0; i < array.size(); i++) {
                    result[i] = array.get(i).getAsInt();
                }
                return result;
            }
            long[] result = new long[array.size()];
            for (int i = 0; i < array.size(); i++) {
                result[i] = array.get(i).getAsLong();
            }
            return result;
        }

        if (allNumbers) {
            double[] result = new double[array.size()];
            for (int i = 0; i < array.size(); i++) {
                result[i] = array.get(i).getAsDouble();
            }
            return result;
        }

        if (allBooleans) {
            Boolean[] result = new Boolean[array.size()];
            for (int i = 0; i < array.size(); i++) {
                result[i] = array.get(i).getAsBoolean();
            }
            return result;
        }

        if (allStrings) {
            String[] result = new String[array.size()];
            for (int i = 0; i < array.size(); i++) {
                result[i] = array.get(i).getAsString();
            }
            return result;
        }

        return array;
    }

    private Comment deserializeComment(JsonObject json) {
        String content = json.get("content").getAsString();
        CommentStyle style;
        if (json.has("style")) {
            style = parseEnum(CommentStyle.class, json.get("style").getAsString());
        } else {
            // Формат до появления style: форму комментария выдавал только перевод строки в тексте
            style = content.contains("\n") ? CommentStyle.BLOCK : CommentStyle.LINE;
        }
        return Comment.fromUnescaped(content, style);
    }

    private <E extends Enum<E>> E parseEnum(Class<E> enumClass, String value) {
        if (value == null) {
            return null;
        }
        String enumName = TransliterationUtils.snakeToCamel(value).toUpperCase();
        try {
            return Enum.valueOf(enumClass, enumName);
        } catch (IllegalArgumentException e) {
            // Try direct match
            for (E enumConstant : enumClass.getEnumConstants()) {
                if (enumConstant.name().equalsIgnoreCase(enumName) ||
                        enumConstant.name().equalsIgnoreCase(value)) {
                    return enumConstant;
                }
            }
            throw new MeaningTreeSerializationException("Cannot parse enum " + enumClass.getSimpleName() + " from: " + value);
        }
    }
}
