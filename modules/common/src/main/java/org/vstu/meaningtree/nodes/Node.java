package org.vstu.meaningtree.nodes;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.vstu.meaningtree.iterators.DFSNodeIterator;
import org.vstu.meaningtree.iterators.utils.*;
import org.vstu.meaningtree.utils.Label;
import org.vstu.meaningtree.utils.LabelAttachable;
import org.vstu.meaningtree.utils.ReplaceResult;
import org.vstu.meaningtree.utils.ReplaceStatus;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.util.*;
import org.vstu.meaningtree.utils.IdCounter;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

abstract public class Node implements Serializable, Cloneable, LabelAttachable, NodeIterable {
    private static final IdCounter _id_generator = new IdCounter();
    protected long _id = _id_generator.next();

    /**
     * Внимание! После вызова этого метода, все новые узлы дерева начнут нумерацию своего id с нуля.
     * Это может привести к конфликтам. Убедитесь, что новые узлы не будут сравниваться по id с предыдущими узлами
     */
    public static void resetIdCounter() {
        System.err.println("Warning! Node counter was reset. It may cause conflicts");
        _id_generator.reset(0);
    }

    public static void setupId(long startId) {
        _id_generator.reset(startId);
    }

    /** Сохраняет уже выданные id при создании новых узлов для восстановленного дерева. */
    public static void advanceIdCounter(long minimum) {
        _id_generator.advance(minimum);
    }

    /**
     * Открывает для текущего потока собственный счётчик id узлов (см. {@link IdCounter}).
     * Обязательно парный вызов {@link #exitThreadIdScope()} в {@code finally}.
     */
    public static void enterThreadIdScope(long startId) {
        _id_generator.enterThreadScope(startId);
    }

    public static void exitThreadIdScope() {
        _id_generator.exitThreadScope();
    }

    @Override
    public @NotNull Iterator<NodeInfo> iterator() {
        return new DFSNodeIterator(this, false);
    }

    public List<NodeInfo> iterate(boolean includeSelf) {
        ArrayList<NodeInfo> list = new ArrayList<>();
        var iterator = new DFSNodeIterator(this, includeSelf);
        while (iterator.hasNext()) {
            list.add(iterator.next());
        }
        return list.reversed();
    }

    private Set<Label> _labels = new HashSet<>();

    /**
     * Комментарии, записанные в исходном коде на одной строке с узлом, после него
     * ({@code int s = 0; // acc}). Комментарий на отдельной строке живёт в теле
     * самостоятельным узлом {@link Comment}.
     * <p>
     * В {@link #equals}/{@link #hashCode} не участвуют: комментарий не меняет смысла кода.
     * Пустой список общий и неизменяемый, поэтому узел без комментариев ничего не тратит.
     */
    @TreeNode private List<Comment> _trailingComments = List.of();

    /**
     * Проверяет значение узлов по значению
     * @param o другой объект
     * @return результат эквивалентности
     */
    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Node node = (Node) o;
        return Objects.equals(nonStealthLabels(_labels), nonStealthLabels(node._labels));
    }

    /**
     * Отфильтровывает {@link Label#isStealth() stealth}-метки перед сравнением: они описывают
     * происхождение/служебное состояние узла, а не его содержимое (см. {@link #remap}), поэтому
     * не должны влиять на {@link #equals}.
     */
    private static Set<Label> nonStealthLabels(Set<Label> labels) {
        return labels.stream().filter(label -> !label.isStealth()).collect(Collectors.toSet());
    }

    /**
     * Уникальный хэш-код узла, исходя из его содержимого и типа
     * @return хэш-код
     */
    @Override
    public int hashCode() {
        List<Object> toHash = new ArrayList<>();
        toHash.add(getClass().getSimpleName());
        // toHash.addAll(_labels); WARNING: don't enable this! it may cause bugs with finding node in hash maps
        return Objects.hash(toHash.toArray(new Object[0]));
    }

    /** Returns the stable name of an enum used as a hash input. */
    protected static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }

    @Override
    public Node clone() {
        try {
            Node clone = (Node) super.clone();
            clone._id = getId();
            clone._labels = new HashSet<>(_labels);
            clone._trailingComments = _trailingComments.stream().map(comment -> (Comment) comment.clone()).toList();
            return clone;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError();
        }
    }

    /**
     * @return Клонирует узел, но устанавливает для узла и его дочерних узлов новый id
     */
    public Node freshClone() {
        Node clone = clone();
        Set<Node> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Iterator<NodeInfo> iterator = new DFSNodeIterator(clone, true);
        while (iterator.hasNext()) {
            NodeInfo info = iterator.next();
            if (info == null || !visited.add(info.node())) {
                continue;
            }
            info.node()._id = _id_generator.next();
        }
        return clone;
    }

    public long getId() {
        return _id;
    }

    public List<Comment> getTrailingComments() {
        return Collections.unmodifiableList(_trailingComments);
    }

    public boolean hasTrailingComments() {
        return !_trailingComments.isEmpty();
    }

    public Node addTrailingComment(Comment comment) {
        List<Comment> updated = new ArrayList<>(_trailingComments);
        updated.add(Objects.requireNonNull(comment));
        _trailingComments = updated;
        return this;
    }

    /**
     * Комментарий принадлежит месту в коде, а не объекту: замена узла переносит его
     * комментарии на замену, иначе любая подстановка (вывод типа, нормализация) молча
     * теряла бы их. Именно переносит, а не копирует — иначе один комментарий оказался бы
     * в дереве дважды.
     */
    private static void moveTrailingComments(Node from, Node to) {
        if (from == null || from == to || from._trailingComments.isEmpty()) {
            return;
        }
        List<Comment> moved = from._trailingComments;
        from._trailingComments = List.of();
        for (Comment comment : moved) {
            to.addTrailingComment(comment);
        }
    }

    public boolean uniquenessEquals(Node other) {
        return this.getId() == other.getId();
    }

    private static Field[] getAllFields(Node instance) {
        List<Field> fields = new ArrayList<Field>();
        for (Class<?> c = instance.getClass(); c != null; c = c.getSuperclass()) {
            fields.addAll(Arrays.asList(c.getDeclaredFields()));
        }
        return fields.toArray(new Field[0]);
    }

    /**
     * Установить привязанный тег значения к узлу. Может быть полезен для внешней модификации дерева
     * @param obj - любой объект
     */
    public void setAssignedValueTag(@Nullable Object obj) {
        removeLabel(Label.VALUE);
        _labels.add(new Label(Label.VALUE, obj));
    }

    /**
     * Привязанный тег значения к узлу
     * @return любой объект, привязанный ранее или null
     */
    @Nullable
    public Object getAssignedValueTag() {
        Label label = getLabel(Label.VALUE);
        if (label != null) {
            return label.getAttribute();
        } else {
            return null;
        }
    }

    public String getNodeUniqueName() {
        return this.getClass().getName();
    }

    @Override
    public Node setLabel(Label label) {
        // Метка с таким id уже может быть на узле: set обязан заменить её, иначе останется старый атрибут
        _labels.remove(label);
        _labels.add(label);
        return this;
    }

    @Override
    public Label getLabel(short id) {
        return _labels.stream().filter((Label l) -> l.getId() == id).findFirst().orElse(null);
    }

    @Override
    public boolean hasLabel(short id) {
        return _labels.stream().anyMatch((Label l) -> l.getId() == id);
    }

    /**
     * Помечает узел как отображение другого узла: текст, отрисованный этим узлом, в source map
     * припишется прообразу.
     * <p>
     * Обязателен для всякого узла, созданного во время отрисовки: у потребителя source map на
     * руках только исходное дерево, и id эфемерного узла ему указать не на что, а прообраз без
     * метки вовсе выпал бы из разметки. См. {@link org.vstu.meaningtree.languages.SourceMapGenerator}.
     * <p>
     * Возвращает сам узел, чтобы метку можно было навесить прямо в выражении создания.
     */
    @SuppressWarnings("unchecked")
    public <T extends Node> T remap(Node other) {
        setLabel(new Label(Label.REMAPPED, other.getId()).setStealth());
        return (T) this;
    }

    /**
     * {@link #remap} для узла и всех его потомков: так помечается синтетическое поддерево,
     * которое целиком происходит из одного узла.
     */
    public <T extends Node> T remapTree(Node other) {
        for (NodeInfo info : this) {
            info.node().remap(other);
        }
        return remap(other);
    }

    @Override
    public boolean removeLabel(Label label) {
        return _labels.remove(label);
    }

    @Override
    public Set<Label> getAllLabels() {
        return Set.copyOf(_labels);
    }

    public FieldDescriptor getFieldDescriptor(String fieldName) {
        return getFieldDescriptors().getOrDefault(fieldName, null);
    }

    public List<Node> allChildren() {
        return StreamSupport.stream(
                Spliterators.spliteratorUnknownSize(iterator(), Spliterator.ORDERED),
                false // параллельный ли стрим (false = последовательный)
        ).map(NodeInfo::node).toList();
    }

    public Map<String, FieldDescriptor> getFieldDescriptors() {
        Map<String, FieldDescriptor> result = new HashMap<>();
        for (Field field : getAllFields(this)) {
            TreeNode treeNode = (TreeNode) Arrays.stream(field.getAnnotations())
                    .filter((ann) -> ann instanceof TreeNode)
                    .findFirst().orElse(null);
            if (treeNode != null) {
                String name = treeNode.alias() != null && !treeNode.alias().isEmpty() ? treeNode.alias() : field.getName();
                Object value;
                try {
                    field.setAccessible(true);
                    value = field.get(this);
                } catch (IllegalAccessException e) {
                    continue;
                }
                if (value instanceof Collection<?>) {
                    result.put(name, new CollectionFieldDescriptor(this, name, field, treeNode.readOnly()));
                } else if (value instanceof Node[]) {
                    result.put(name, new ArrayFieldDescriptor(this, name, field, treeNode.readOnly()));
                } else if (value instanceof Node) {
                    result.put(name, new NodeFieldDescriptor(this, name, field, treeNode.readOnly()));
                } else if (value instanceof Optional<?> opt && (opt.isPresent() ? opt.get() instanceof Node : true)) {
                    result.put(name, new NodeFieldDescriptor(this, name, field, treeNode.readOnly()));
                }
            }
        }
        return result;
    }

    /**
     * Выполняет замену напрямую в узле без уведомления MeaningTree.
     * Если узел принадлежит MeaningTree с уже построенными индексами/кэшем, вызывающая сторона должна
     * самостоятельно инвалидировать их через MeaningTree.invalidateCache().
     */
    public ReplaceResult replace(FieldDescriptor slot, Node newNode) {
        return doReplace(slot, newNode);
    }

    /**
     * Выполняет замену напрямую в узле без уведомления MeaningTree.
     * Если узел принадлежит MeaningTree с уже построенными индексами/кэшем, вызывающая сторона должна
     * самостоятельно инвалидировать их через MeaningTree.invalidateCache().
     */
    public ReplaceResult replace(NodeInfo target, Node newNode) {
        if (target == null || target.field() == null) {
            return new ReplaceResult(ReplaceStatus.FIELD_NOT_FOUND, "NodeInfo does not contain replaceable field", null, null, newNode);
        }
        return replace(target.field(), newNode);
    }

    /**
     * Выполняет замену напрямую в поддереве без уведомления MeaningTree.
     * Если узел принадлежит MeaningTree с уже построенными индексами/кэшем, вызывающая сторона должна
     * самостоятельно инвалидировать их через MeaningTree.invalidateCache().
     */
    public ReplaceResult replaceFirst(Predicate<NodeInfo> matcher, Function<Node, Node> replacer) {
        Objects.requireNonNull(matcher, "matcher is required");
        Objects.requireNonNull(replacer, "replacer is required");

        ReplaceResult lastFailure = new ReplaceResult(ReplaceStatus.FIELD_NOT_FOUND, "No matched nodes to replace", null, null, null);
        Iterator<NodeInfo> iterator = new DFSNodeIterator(this, true);
        while (iterator.hasNext()) {
            NodeInfo info = iterator.next();
            if (!matcher.test(info)) {
                continue;
            }
            ReplaceResult result = replace(info, replacer.apply(info.node()));
            if (result.isSuccess()) {
                return result;
            }
            lastFailure = result;
        }
        return lastFailure;
    }

    /**
     * Выполняет массовые замены напрямую в поддереве без уведомления MeaningTree.
     * Если узел принадлежит MeaningTree с уже построенными индексами/кэшем, вызывающая сторона должна
     * самостоятельно инвалидировать их через MeaningTree.invalidateCache().
     */
    public List<ReplaceResult> replaceAll(Predicate<NodeInfo> matcher, Function<Node, Node> replacer) {
        Objects.requireNonNull(matcher, "matcher is required");
        Objects.requireNonNull(replacer, "replacer is required");

        List<NodeInfo> matches = new ArrayList<>();
        Iterator<NodeInfo> iterator = new DFSNodeIterator(this, true);
        while (iterator.hasNext()) {
            NodeInfo info = iterator.next();
            if (matcher.test(info)) {
                matches.add(info);
            }
        }

        matches.sort((left, right) -> {
            int byDepth = Integer.compare(right.depth(), left.depth());
            if (byDepth != 0) {
                return byDepth;
            }
            if (left.field() != null && right.field() != null
                    && Objects.equals(left.field().getOwner(), right.field().getOwner())
                    && Objects.equals(left.field().getName(), right.field().getName())
                    && left.field().isIndexed() && right.field().isIndexed()) {
                return Integer.compare(right.field().getIndex(), left.field().getIndex());
            }
            return 0;
        });

        List<ReplaceResult> results = new ArrayList<>();
        for (NodeInfo info : matches) {
            results.add(replace(info, replacer.apply(info.node())));
        }
        return List.copyOf(results);
    }

    private ReplaceResult doReplace(FieldDescriptor slot, Node newNode) {
        if (slot == null) {
            return new ReplaceResult(ReplaceStatus.FIELD_NOT_FOUND, "Field descriptor is null", null, null, newNode);
        }
        if (newNode == null) {
            return new ReplaceResult(ReplaceStatus.NULL_VALUE, "Replacement node is null", slot, null, null);
        }
        if (slot.getOwner() == null) {
            return new ReplaceResult(ReplaceStatus.FIELD_NOT_FOUND, "Field descriptor owner is null", slot, null, newNode);
        }
        if (slot.isReadOnly()) {
            return new ReplaceResult(ReplaceStatus.READ_ONLY, "Field is read-only", slot, null, newNode);
        }

        FieldDescriptor baseDescriptor = slot.getOwner().getFieldDescriptor(slot.getName());
        if (baseDescriptor == null) {
            return new ReplaceResult(ReplaceStatus.FIELD_NOT_FOUND, "Field does not exist in owner", slot, null, newNode);
        }

        if (slot instanceof NodeFieldDescriptor) {
            if (slot.isIndexed()) {
                return new ReplaceResult(ReplaceStatus.TYPE_MISMATCH, "Node field cannot have index", slot, null, newNode);
            }
            if (!slot.getType().isAssignableFrom(newNode.getClass())) {
                return new ReplaceResult(ReplaceStatus.TYPE_MISMATCH, "Replacement type is incompatible with field type", slot, null, newNode);
            }
            try {
                slot.ensureWritable();
                Node oldNode = ((NodeFieldDescriptor) slot).get();
                slot.getRawField().set(slot.getOwner(), newNode);
                moveTrailingComments(oldNode, newNode);
                return new ReplaceResult(ReplaceStatus.OK, "Node replaced", slot, oldNode, newNode);
            } catch (IllegalAccessException e) {
                return new ReplaceResult(ReplaceStatus.ILLEGAL_ACCESS, e.getMessage(), slot, null, newNode);
            }
        }

        if (slot instanceof ArrayFieldDescriptor arraySlot) {
            if (!slot.isIndexed()) {
                return new ReplaceResult(ReplaceStatus.INDEX_OUT_OF_BOUNDS, "Array replacement requires element index", slot, null, newNode);
            }
            Class<?> elementType = slot.elementTypeHint();
            if (elementType != null && !elementType.isAssignableFrom(newNode.getClass())) {
                return new ReplaceResult(ReplaceStatus.TYPE_MISMATCH, "Replacement type is incompatible with array element type", slot, null, newNode);
            }
            try {
                Node[] array = arraySlot.getArray();
                int index = slot.getIndex();
                if (index < 0 || index >= array.length) {
                    return new ReplaceResult(ReplaceStatus.INDEX_OUT_OF_BOUNDS, "Array index is out of bounds", slot, null, newNode);
                }
                Node oldNode = array[index];
                array[index] = newNode;
                moveTrailingComments(oldNode, newNode);
                return new ReplaceResult(ReplaceStatus.OK, "Array element replaced", slot, oldNode, newNode);
            } catch (IllegalAccessException e) {
                return new ReplaceResult(ReplaceStatus.ILLEGAL_ACCESS, e.getMessage(), slot, null, newNode);
            }
        }

        if (slot instanceof CollectionFieldDescriptor collectionSlot) {
            if (!slot.isIndexed()) {
                return new ReplaceResult(ReplaceStatus.INDEX_OUT_OF_BOUNDS, "Collection replacement requires element index", slot, null, newNode);
            }
            Class<?> elementType = slot.elementTypeHint();
            if (elementType != null && Node.class.isAssignableFrom(elementType) && !elementType.isAssignableFrom(newNode.getClass())) {
                return new ReplaceResult(ReplaceStatus.TYPE_MISMATCH, "Replacement type is incompatible with collection element type", slot, null, newNode);
            }
            try {
                Collection<? extends Node> sourceCollection = collectionSlot.get();
                if (!(sourceCollection instanceof List<?> sourceList)) {
                    return new ReplaceResult(ReplaceStatus.TYPE_MISMATCH, "Indexed replacement is supported only for list-based collections", slot, null, newNode);
                }
                int index = slot.getIndex();
                if (index < 0 || index >= sourceList.size()) {
                    return new ReplaceResult(ReplaceStatus.INDEX_OUT_OF_BOUNDS, "Collection index is out of bounds", slot, null, newNode);
                }
                List<Node> mutableCopy = new ArrayList<>(sourceList.size());
                for (Object element : sourceList) {
                    mutableCopy.add((Node) element);
                }
                Node oldNode = mutableCopy.set(index, newNode);
                slot.ensureWritable();
                slot.getRawField().set(slot.getOwner(), mutableCopy);
                moveTrailingComments(oldNode, newNode);
                return new ReplaceResult(ReplaceStatus.OK, "Collection element replaced", slot, oldNode, newNode);
            } catch (IllegalAccessException e) {
                return new ReplaceResult(ReplaceStatus.ILLEGAL_ACCESS, e.getMessage(), slot, null, newNode);
            }
        }

        return new ReplaceResult(ReplaceStatus.FIELD_NOT_FOUND, "Unsupported field descriptor type: " + slot.getClass().getSimpleName(), slot, null, newNode);
    }

    @Override
    public String toString() {
        return "Node<type: %s, id: %d>".formatted(getClass().getSimpleName(), getId());
    }
}
