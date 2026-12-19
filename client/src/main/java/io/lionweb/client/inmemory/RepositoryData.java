package io.lionweb.client.inmemory;

import io.lionweb.client.api.ClassifierKey;
import io.lionweb.client.api.ClassifierResult;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedContainmentValue;
import io.lionweb.serialization.data.SerializedPropertyValue;
import io.lionweb.serialization.data.SerializedReferenceValue;
import io.lionweb.utils.IdUtils;
import io.lionweb.validation.ValidationResult;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Holds all node data for a single repository.
 *
 * <p><b>Thread-safety:</b> the content is changed only while holding the write lock of {@link
 * #lock}: by the transactional commands of the bulk API ({@link #storeTransactional}, {@link
 * #createPartitionsTransactional}, {@link #deletePartitionsTransactional}) and by the methods
 * applying the commands of the delta protocol. Reads which must see a consistent state (such as
 * {@link #retrieveReportingUnknown}) must hold the read lock. {@link InMemoryServer} does so for
 * the bulk commands, and the delta command and query receivers do so for the delta protocol. The
 * {@code ConcurrentHashMap} used for {@link #nodesByID} should not be mistaken for a broader
 * thread-safety guarantee: the stored nodes are changed in place by some commands.
 */
class RepositoryData {
  @NotNull RepositoryConfiguration configuration;
  final PartitionIDs partitionIDs = new PartitionIDs();

  /**
   * The ids of the partitions, in creation order. Membership checks, additions and removals are
   * O(1) (a linked hash set). Listing the partitions returns a cached list, rebuilt only after the
   * partitions changed, so that repeated listings cost nothing.
   */
  static final class PartitionIDs extends AbstractSet<String> {
    private final Set<String> ids = new LinkedHashSet<>();

    /**
     * The ids as a list, never modified, or null after a change. Readers holding the read lock may
     * build it concurrently, hence volatile.
     */
    private volatile @Nullable List<String> snapshot;

    @Override
    public int size() {
      return ids.size();
    }

    @Override
    public boolean contains(Object o) {
      return ids.contains(o);
    }

    @Override
    public boolean add(String id) {
      return changed(ids.add(id));
    }

    @Override
    public boolean remove(Object o) {
      return changed(ids.remove(o));
    }

    @Override
    public boolean removeAll(Collection<?> toRemove) {
      boolean changed = false;
      for (Object id : toRemove) {
        changed |= ids.remove(id);
      }
      return changed(changed);
    }

    @Override
    public void clear() {
      changed(!ids.isEmpty());
      ids.clear();
    }

    private boolean changed(boolean changed) {
      if (changed) {
        snapshot = null;
      }
      return changed;
    }

    @Override
    public Object[] toArray() {
      return snapshot().toArray();
    }

    private List<String> snapshot() {
      List<String> current = snapshot;
      if (current == null) {
        current = Collections.unmodifiableList(new ArrayList<>(ids));
        snapshot = current;
      }
      return current;
    }

    /** The list of the ids, if the partitions did not change since it was last built. */
    @Nullable
    List<String> cachedSnapshot() {
      return snapshot;
    }

    /**
     * The ids at the time of the call, in creation order, as a list which cannot be modified and
     * which is not affected by later changes to the partitions. Nothing is copied, unless the
     * partitions changed since the last call.
     */
    List<String> unmodifiableSnapshot() {
      return snapshot();
    }

    @Override
    public Iterator<String> iterator() {
      Iterator<String> it = ids.iterator();
      return new Iterator<String>() {
        @Override
        public boolean hasNext() {
          return it.hasNext();
        }

        @Override
        public String next() {
          return it.next();
        }

        @Override
        public void remove() {
          it.remove();
          snapshot = null;
        }
      };
    }
  }

  final Map<String, SerializedClassifierInstance> nodesByID = new ConcurrentHashMap<>();

  /** Pre-computed index: ClassifierKey → list of node IDs. Kept in sync with nodesByID. */
  private final @Nullable Map<ClassifierKey, List<String>> classifierIndex;

  private final boolean materializeClassifierIndex;

  private int currentVersion = 0;
  private int nextId = 1;

  private ClassifierKey classifierKeyOf(SerializedClassifierInstance node) {
    MetaPointer mp = node.getClassifier();
    return new ClassifierKey(mp.getLanguage(), mp.getKey());
  }

  private void indexAdd(SerializedClassifierInstance node) {
    if (!materializeClassifierIndex) return;
    classifierIndex
        .computeIfAbsent(classifierKeyOf(node), k -> new ArrayList<>())
        .add(node.getID());
  }

  private void indexRemove(SerializedClassifierInstance node) {
    if (!materializeClassifierIndex) return;
    ClassifierKey key = classifierKeyOf(node);
    List<String> ids = classifierIndex.get(key);
    if (ids != null) {
      removeLast(ids, node.getID());
      if (ids.isEmpty()) {
        classifierIndex.remove(key);
      }
    }
  }

  /**
   * Removes an id from a list of the classifier index, looking for it from the end: an id is listed
   * once, and nodes which are deleted are more often recent ones.
   */
  private static void removeLast(List<String> ids, String id) {
    int index = ids.lastIndexOf(id);
    if (index >= 0) {
      ids.remove(index);
    }
  }

  /**
   * Returns pre-computed classifier → result map, applying an optional node-ID limit per
   * classifier.
   */
  Map<ClassifierKey, ClassifierResult> nodesByClassifier(Integer limit) {
    int actualLimit = (limit != null) ? limit : Integer.MAX_VALUE;
    Map<ClassifierKey, List<String>> index;
    if (materializeClassifierIndex) {
      index = classifierIndex;
    } else {
      index = new HashMap<>();
      for (SerializedClassifierInstance node : nodesByID.values()) {
        index.computeIfAbsent(classifierKeyOf(node), k -> new ArrayList<>()).add(node.getID());
      }
    }
    Map<ClassifierKey, ClassifierResult> result = new HashMap<>(index.size() * 2);
    for (Map.Entry<ClassifierKey, List<String>> entry : index.entrySet()) {
      List<String> allIds = entry.getValue();
      int total = allIds.size();
      Set<String> limitedIds =
          new HashSet<>(actualLimit >= total ? allIds : allIds.subList(0, actualLimit));
      result.put(entry.getKey(), new ClassifierResult(limitedIds, total));
    }
    return result;
  }

  ClassifierResult nodesByClassifier(Integer limit, ClassifierKey key) {
    int actualLimit = (limit != null) ? limit : Integer.MAX_VALUE;
    List<String> allIds;
    if (materializeClassifierIndex) {
      allIds = classifierIndex.getOrDefault(key, List.of());
    } else {
      allIds = new ArrayList<>();
      for (SerializedClassifierInstance node : nodesByID.values()) {
        if (key.equals(classifierKeyOf(node))) {
          allIds.add(node.getID());
        }
      }
    }
    int total = allIds.size();
    Set<String> limitedIds =
        new HashSet<>(actualLimit >= total ? allIds : allIds.subList(0, actualLimit));
    return new ClassifierResult(limitedIds, total);
  }

  /**
   * Removes a contained node (a child or an annotation) from the specified container in the
   * repository data.
   *
   * @param containerId the identifier of the container node from which the contained node should be
   *     removed
   * @param containedId the identifier of the contained node to be removed
   */
  private void removeContainedNode(String containerId, String containedId) {
    SerializedClassifierInstance container = nodesByID.get(containerId);
    container.getContainments().forEach(containment -> containment.removeChild(containedId));
    container.removeAnnotation(containedId);
  }

  RepositoryData(@NotNull RepositoryConfiguration configuration) {
    this(configuration, true);
  }

  RepositoryData(
      @NotNull RepositoryConfiguration configuration, boolean materializeClassifierIndex) {
    this.configuration = configuration;
    this.materializeClassifierIndex = materializeClassifierIndex;
    this.classifierIndex = materializeClassifierIndex ? new HashMap<>() : null;
  }

  RepositoryVersionToken bumpVersion() {
    return new RepositoryVersionToken("v-" + ++currentVersion);
  }

  /** The current version, in the same format returned by {@link #bumpVersion()}. */
  RepositoryVersionToken currentVersion() {
    return new RepositoryVersionToken("v-" + currentVersion);
  }

  /**
   * Returns ids which are not used in the repository, and which have never been returned before.
   * Synchronized, as it is invoked both by the bulk API, without holding {@link #lock}, and by the
   * delta protocol.
   */
  synchronized List<String> ids(int count) {
    List<String> res = new ArrayList<>(count);
    while (res.size() < count) {
      String candidate = "id-" + (nextId++);
      if (!nodesByID.containsKey(candidate)) {
        res.add(candidate);
      }
    }
    return res;
  }

  //
  // Transactional commands of the bulk API.
  //
  // Each command first validates the whole request against the current content, without touching
  // it, and works out what has to change. Only when the request is valid the changes are applied,
  // and applying them cannot fail. A rejected command thus leaves nodes, partitions and indexes
  // exactly as they were.
  //

  /**
   * Read-write lock serializing the commands changing the repository, of both the bulk API and the
   * delta protocol, with each other and with the queries.
   */
  final ReadWriteLock lock = new ReentrantReadWriteLock();

  /**
   * Stores the nodes, as the {@code store} command of the bulk API does. If the request would lead
   * to a malformed tree a {@link BulkCommandException} is thrown, and nothing is changed.
   */
  void storeTransactional(List<SerializedClassifierInstance> nodes) {
    new StoreCommand(nodes, false).validate().apply();
  }

  /**
   * Creates new partitions, as the {@code createPartitions} command of the bulk API does. Nodes
   * without parent are the new partitions. For backward compatibility the request may also contain
   * their (new) descendants. If the request is invalid a {@link BulkCommandException} is thrown,
   * and nothing is changed.
   */
  void createPartitionsTransactional(List<SerializedClassifierInstance> nodes) {
    new StoreCommand(nodes, true).validate().apply();
  }

  /**
   * Deletes partitions with all their contents, as the {@code deletePartitions} command of the bulk
   * API does. Unknown ids are ignored. If any of the ids is not the id of a partition a {@link
   * BulkCommandException} is thrown, and nothing is changed.
   */
  void deletePartitionsTransactional(List<String> ids) {
    for (String id : ids) {
      SerializedClassifierInstance node = nodesByID.get(id);
      if (node != null && !partitionIDs.contains(id)) {
        throw BulkCommandException.of(
            BulkMessageKind.NODE_IS_NOT_PARTITION,
            "Node " + id + " is not a partition",
            "nodeId",
            id,
            "parentNodeId",
            String.valueOf(node.getParentNodeID()));
      }
    }
    // The request is valid: from here on nothing can fail
    willChangePartitions();
    List<SerializedClassifierInstance> deleted = new ArrayList<>();
    for (String id : ids) {
      // An id listed twice is not a partition any more the second time
      if (nodesByID.containsKey(id) && partitionIDs.remove(id)) {
        deleteTree(id, deleted);
      }
    }
    indexRemoveAll(deleted);
  }

  //
  // Changes made by the commands of the delta protocol.
  //
  // A delta command changes a few nodes: its caller checks it completely against the current
  // content before changing anything, and then applies it with the methods below. A new tree added
  // by a command is checked with the same code used by the bulk commands, by validateNewTree, which
  // changes nothing. The other methods cannot fail when given valid arguments. They are meant to be
  // called while holding the write lock of #lock.
  //

  //
  // Undo log, used to apply several delta commands atomically (the parts of a composite command).
  //
  // While the log is active, the first change to each node records the node as it was before
  // (or that it did not exist), and the first change to the partitions records their list. Rolling
  // back restores the recorded state. When the log is not active (the normal case) recording costs
  // a field read and a null check.
  //

  /** Marks, in the undo log, a node which did not exist. */
  private static final SerializedClassifierInstance ABSENT = new SerializedClassifierInstance();

  private static final class UndoLog {
    /** The nodes as they were before being changed, by id. ABSENT for the new ones. */
    final Map<String, SerializedClassifierInstance> previousNodes = new HashMap<>();

    /** The ids of the partitions before they changed, or null if they did not change. */
    @Nullable List<String> previousPartitions;
  }

  private @Nullable UndoLog undoLog;

  /**
   * Starts recording the changes, so that they can be undone with {@link #rollback()}. It must be
   * called while holding the write lock of {@link #lock}, and followed by {@link #commit()} or
   * {@link #rollback()} before releasing it.
   */
  void beginUndoLog() {
    if (undoLog != null) {
      throw new IllegalStateException("The undo log is already active");
    }
    undoLog = new UndoLog();
  }

  /** Stops recording the changes, keeping them. */
  void commit() {
    undoLog = null;
  }

  /** Undoes all the changes made since {@link #beginUndoLog()}, and stops recording them. */
  // ABSENT is a sentinel
  @SuppressWarnings("ReferenceEquality")
  void rollback() {
    UndoLog log = undoLog;
    if (log == null) {
      throw new IllegalStateException("The undo log is not active");
    }
    undoLog = null;
    for (Map.Entry<String, SerializedClassifierInstance> entry : log.previousNodes.entrySet()) {
      String id = entry.getKey();
      SerializedClassifierInstance current = nodesByID.remove(id);
      if (current != null) {
        indexRemove(current);
      }
      SerializedClassifierInstance previous = entry.getValue();
      if (previous != ABSENT) {
        nodesByID.put(id, previous);
        indexAdd(previous);
      }
    }
    if (log.previousPartitions != null) {
      partitionIDs.clear();
      partitionIDs.addAll(log.previousPartitions);
    }
  }

  /**
   * To be called before changing a stored node in place: if the undo log is active, and the node
   * was not changed before, a copy of it is recorded.
   */
  void willChange(@NotNull SerializedClassifierInstance node) {
    UndoLog log = undoLog;
    if (log != null && !log.previousNodes.containsKey(node.getID())) {
      log.previousNodes.put(node.getID(), copyOf(node));
    }
  }

  /** To be called before removing a stored node, which is then not changed any more. */
  private void willRemove(@NotNull SerializedClassifierInstance node) {
    UndoLog log = undoLog;
    if (log != null) {
      log.previousNodes.putIfAbsent(node.getID(), node);
    }
  }

  /** To be called before storing a node with the given id, replacing the one stored, if any. */
  private void willStore(@NotNull String id) {
    UndoLog log = undoLog;
    if (log != null && !log.previousNodes.containsKey(id)) {
      SerializedClassifierInstance stored = nodesByID.get(id);
      log.previousNodes.put(id, stored == null ? ABSENT : copyOf(stored));
    }
  }

  /** To be called before changing the partitions. */
  private void willChangePartitions() {
    UndoLog log = undoLog;
    if (log != null && log.previousPartitions == null) {
      log.previousPartitions = partitionIDs.unmodifiableSnapshot();
    }
  }

  /** A deep copy of a node, sharing only the immutable parts. */
  static @NotNull SerializedClassifierInstance copyOf(@NotNull SerializedClassifierInstance node) {
    List<SerializedPropertyValue> properties = node.getProperties();
    List<SerializedContainmentValue> containments = node.getContainments();
    List<SerializedReferenceValue> references = node.getReferences();
    List<String> annotations = node.getAnnotations();
    SerializedClassifierInstance copy =
        new SerializedClassifierInstance(
            properties.size(), containments.size(), references.size(), annotations.size());
    copy.setID(node.getID());
    copy.setClassifier(node.getClassifier());
    copy.setParentNodeID(node.getParentNodeID());
    for (int i = 0, n = properties.size(); i < n; i++) {
      // Property values are immutable
      copy.unsafeAppendPropertyValue(properties.get(i));
    }
    for (int i = 0, n = containments.size(); i < n; i++) {
      SerializedContainmentValue containment = containments.get(i);
      copy.unsafeAppendContainmentValue(
          new SerializedContainmentValue(
              containment.getMetaPointer(), new ArrayList<>(containment.getChildrenIds())));
    }
    for (int i = 0, n = references.size(); i < n; i++) {
      SerializedReferenceValue reference = references.get(i);
      List<SerializedReferenceValue.Entry> entries = reference.getValue();
      List<SerializedReferenceValue.Entry> copiedEntries = new ArrayList<>(entries.size());
      for (int j = 0, m = entries.size(); j < m; j++) {
        SerializedReferenceValue.Entry entry = entries.get(j);
        copiedEntries.add(
            new SerializedReferenceValue.Entry(entry.getReference(), entry.getResolveInfo()));
      }
      copy.unsafeAppendReferenceValue(
          new SerializedReferenceValue(reference.getMetaPointer(), copiedEntries));
    }
    if (!annotations.isEmpty()) {
      copy.setAnnotations(new ArrayList<>(annotations));
    }
    return copy;
  }

  /** A new tree, checked against the content of the repository, which can be added to it. */
  static final class NewTree {
    private final StoreCommand command;
    private final String rootId;

    private NewTree(StoreCommand command, String rootId) {
      this.command = command;
      this.rootId = rootId;
    }

    @NotNull
    String getRootId() {
      return rootId;
    }

    /**
     * Adds the nodes of the tree to the repository. The caller must then add the root to the nodes
     * contained by its parent.
     */
    void apply() {
      command.apply();
    }
  }

  /**
   * Checks that the nodes form a new tree, to be placed under the given stored node: all the nodes
   * must be new, the root (the only node not contained in another node of the tree) must have the
   * given node as parent, and the other nodes must have as parent the node containing them. Nothing
   * is changed.
   *
   * @throws BulkCommandException if the nodes are not a valid new tree
   */
  @NotNull
  NewTree validateNewTree(
      @NotNull String parentId, @NotNull List<SerializedClassifierInstance> nodes) {
    StoreCommand command = new StoreCommand(nodes, false, parentId).validate();
    return new NewTree(command, command.ids[command.treeRoot]);
  }

  /**
   * The ids of the nodes held by a containment of a stored node, or by its annotations when the
   * containment is null.
   */
  @NotNull
  List<String> contained(@NotNull String containerId, @Nullable MetaPointer containment) {
    SerializedClassifierInstance container = nodesByID.get(containerId);
    return containment == null
        ? container.getAnnotations()
        : container.getContainmentValues(containment);
  }

  /**
   * Inserts a node at the given index of a containment of a stored node, or of its annotations when
   * the containment is null. The parent of the node is not changed.
   */
  void insertContained(
      @NotNull String containerId, @Nullable MetaPointer containment, int index, String id) {
    SerializedClassifierInstance container = nodesByID.get(containerId);
    willChange(container);
    if (containment == null) {
      List<String> annotations = new ArrayList<>(container.getAnnotations().size() + 1);
      annotations.addAll(container.getAnnotations());
      annotations.add(index, id);
      container.setAnnotations(annotations);
    } else {
      container.addChild(containment, id, index);
    }
  }

  /**
   * Sets the node held at the given index of a containment of a stored node, or of its annotations
   * when the containment is null, removing the one held there; if {@code removedIndex} is not
   * negative, the node at such index is removed, after setting the other. The parents of the nodes
   * are not changed, and nothing is deleted.
   */
  void setContained(
      @NotNull String containerId,
      @Nullable MetaPointer containment,
      int index,
      @Nullable String id,
      int removedIndex) {
    SerializedClassifierInstance container = nodesByID.get(containerId);
    willChange(container);
    List<String> contents = new ArrayList<>(contained(containerId, containment));
    if (id != null) {
      contents.set(index, id);
    }
    if (removedIndex >= 0) {
      contents.remove(removedIndex);
    }
    setContents(container, containment, contents);
  }

  /**
   * Moves the node at {@code oldIndex} of a containment of a stored node, or of its annotations
   * when the containment is null, to {@code newIndex}, the index it has once removed from {@code
   * oldIndex}.
   */
  void moveContained(
      @NotNull String containerId, @Nullable MetaPointer containment, int oldIndex, int newIndex) {
    SerializedClassifierInstance container = nodesByID.get(containerId);
    willChange(container);
    List<String> contents = new ArrayList<>(contained(containerId, containment));
    contents.add(newIndex, contents.remove(oldIndex));
    setContents(container, containment, contents);
  }

  private static void setContents(
      SerializedClassifierInstance container,
      @Nullable MetaPointer containment,
      List<String> contents) {
    if (containment == null) {
      container.setAnnotations(contents);
    } else {
      List<SerializedContainmentValue> containments = container.getContainments();
      for (int i = 0, n = containments.size(); i < n; i++) {
        SerializedContainmentValue value = containments.get(i);
        if (containment.equals(value.getMetaPointer())) {
          value.setChildrenIds(contents);
          return;
        }
      }
    }
  }

  /**
   * Removes the node at the given index of a containment of a stored node, or of its annotations
   * when the containment is null. The node is not deleted.
   */
  void removeContained(@NotNull String containerId, @Nullable MetaPointer containment, int index) {
    setContained(containerId, containment, index, null, index);
  }

  /** Sets the parent of a stored node. */
  void setParent(@NotNull String id, @NotNull String parentId) {
    SerializedClassifierInstance node = nodesByID.get(id);
    willChange(node);
    node.setParentNodeID(parentId);
  }

  /** Changes the classifier of a stored node, updating the classifier index. */
  void changeClassifier(@NotNull String id, @NotNull MetaPointer classifier) {
    SerializedClassifierInstance node = nodesByID.get(id);
    willChange(node);
    indexRemove(node);
    node.setClassifier(classifier);
    indexAdd(node);
  }

  /**
   * Deletes a stored node and all it contains. The node must already have been removed from the
   * nodes held by its parent.
   */
  void deleteContainedTree(@NotNull String id) {
    List<SerializedClassifierInstance> deleted = new ArrayList<>();
    deleteTree(id, deleted);
    indexRemoveAll(deleted);
  }

  /**
   * Removes a node and all it contains from {@link #nodesByID}, adding the nodes to {@code
   * deleted}. Nodes which are not stored are skipped.
   */
  private void deleteTree(String rootId, List<SerializedClassifierInstance> deleted) {
    int first = deleted.size();
    int next = first;
    SerializedClassifierInstance root = nodesByID.remove(rootId);
    if (root != null) {
      deleted.add(root);
    }
    // The part of the list from next on is the queue of the nodes whose contents are to be deleted
    while (next < deleted.size()) {
      SerializedClassifierInstance node = deleted.get(next++);
      List<SerializedContainmentValue> containments = node.getContainments();
      for (int c = 0, n = containments.size(); c < n; c++) {
        List<String> children = containments.get(c).getChildrenIds();
        for (int i = 0, m = children.size(); i < m; i++) {
          SerializedClassifierInstance child = nodesByID.remove(children.get(i));
          if (child != null) {
            deleted.add(child);
          }
        }
      }
      List<String> annotations = node.getAnnotations();
      for (int i = 0, m = annotations.size(); i < m; i++) {
        SerializedClassifierInstance annotation = nodesByID.remove(annotations.get(i));
        if (annotation != null) {
          deleted.add(annotation);
        }
      }
    }
    if (undoLog != null) {
      for (int i = first, n = deleted.size(); i < n; i++) {
        willRemove(deleted.get(i));
      }
    }
  }

  /** Removes from the classifier index nodes which have been deleted. */
  private void indexRemoveAll(List<SerializedClassifierInstance> deleted) {
    if (!materializeClassifierIndex || deleted.isEmpty()) return;
    if (deleted.size() == 1) {
      indexRemove(deleted.get(0));
      return;
    }
    // Removing an id from a list of the index scans the list, and shifts part of it: when several
    // nodes of a classifier are deleted the list is gone through once for all of them instead
    Map<MetaPointer, List<String>> idsByClassifier = new HashMap<>();
    for (int i = 0, n = deleted.size(); i < n; i++) {
      SerializedClassifierInstance node = deleted.get(i);
      idsByClassifier
          .computeIfAbsent(node.getClassifier(), k -> new ArrayList<>())
          .add(node.getID());
    }
    for (Map.Entry<MetaPointer, List<String>> entry : idsByClassifier.entrySet()) {
      MetaPointer classifier = entry.getKey();
      ClassifierKey key = new ClassifierKey(classifier.getLanguage(), classifier.getKey());
      List<String> removedIds = entry.getValue();
      List<String> ids = classifierIndex.get(key);
      if (ids == null) {
        continue;
      }
      if (removedIds.size() < 4) {
        for (int i = 0, n = removedIds.size(); i < n; i++) {
          removeLast(ids, removedIds.get(i));
        }
      } else {
        ids.removeAll(new HashSet<>(removedIds));
      }
      if (ids.isEmpty()) {
        classifierIndex.remove(key);
      }
    }
  }

  private static BulkCommandException parentMissing(String nodeId, String message) {
    return BulkCommandException.of(BulkMessageKind.PARENT_MISSING, message, "nodeId", nodeId);
  }

  /** A stored node, not in the request, which a node in the request takes from its parent. */
  private static final class Move {
    /** Position, in the request, of the node which now contains the moved node. */
    final int newParent;

    /** The moved node, as it is stored. */
    final SerializedClassifierInstance node;

    /** Position, in the request, of the parent the node is taken from, or -1 if not there. */
    int oldParent = -1;

    /** Whether the old parent is in the request, and it does not list the node any more. */
    boolean released;

    /** Whether the node has to be removed from the old parent, which is not in the request. */
    boolean removeFromOldParent;

    Move(int newParent, SerializedClassifierInstance node) {
      this.newParent = newParent;
      this.node = node;
    }
  }

  /**
   * A {@code store} or {@code createPartitions} command: {@link #validate()} checks the request and
   * works out what has to change, without changing anything, and {@link #apply()} changes the
   * repository.
   *
   * <p>The validation is designed to cost little more than the store itself. In particular:
   *
   * <ul>
   *   <li>The nodes of the request are indexed by id in one array (an open addressing hash table
   *       holding positions in the request), and all that is tracked per node is held in arrays
   *       indexed by position. No object is allocated per node.
   *   <li>Reading the nodes from memory is most of the cost, for large requests: the nodes are gone
   *       through once to index them and once to check them, and they are not read again to apply
   *       the command.
   *   <li>For a node in the request contained in another node in the request, the container is
   *       recorded while going through the containments: checking the parent, and looking for
   *       cycles, is then done on arrays, without looking up ids. A contained node which, in the
   *       request, comes right after the previous one or right after its container is found without
   *       looking up its id either.
   *   <li>Nodes which are stored and are not in the request are looked at only when a node in the
   *       request takes them from their parent, or stops containing them. Children which stay where
   *       they are, in the same order, are recognized by comparing the list of children with the
   *       stored one.
   *   <li>The stored tree is known to be valid. Ancestors which are not in the request are thus
   *       walked only starting from stored nodes which change parent, as only such nodes can close
   *       a cycle.
   * </ul>
   */
  private final class StoreCommand {
    private final boolean creatingPartitions;

    /**
     * When the request is a new tree, to be placed under a stored node: the id of such node. Null
     * otherwise.
     */
    private final @Nullable String treeParent;

    /** Whether all the nodes of the request must be new: partitions, or a new tree. */
    private final boolean allNew;

    /** When the request is a new tree, the position of its root, or -1 if not found yet. */
    private int treeRoot = -1;

    /** The nodes of the request, in the order of the request. */
    private final SerializedClassifierInstance[] nodes;

    private final int size;

    /** The ids of the nodes of the request. */
    private final String[] ids;

    /**
     * Hash table of the ids of the nodes of the request: each slot is zero if it is free, otherwise
     * it holds the hash code of an id (in the upper half) and the position of its node plus one (in
     * the lower half). Collisions are solved by using the next slot.
     */
    private final long[] slots;

    private final int slotShift;

    /**
     * Where the next contained node is expected to be in the request: right after the previous one.
     * Nodes are usually sent in an order in which this is often the case, and then the node is
     * found without looking it up in the hash table.
     */
    private int expectedPosition;

    /**
     * For each node of the request the position, in the request, of the node containing it, or -1
     * if no node of the request contains it.
     */
    private final int[] container;

    /** For each node of the request the stored node with the same id. Null if they are all new. */
    private final @Nullable SerializedClassifierInstance[] stored;

    private final List<String> newPartitions = new ArrayList<>();

    /** Stored nodes, not in the request, which are taken from their parent, by id. */
    private @Nullable Map<String, Move> moves;

    /** Positions of the nodes of the request which are stored under a different parent. */
    private int[] reparented = NO_POSITIONS;

    private int reparentedCount;

    /**
     * Positions of the nodes of the request whose parent has to be checked after all the nodes have
     * been visited: the ones whose parent was not found to be right when they were visited, as it
     * happens when the parent comes later in the request, and the ones found to be contained in a
     * node after they were visited. Indexed by position in the request, so that they are checked in
     * the order of the request without sorting them, and each once. Allocated when needed.
     */
    private @Nullable boolean[] parentsToCheck;

    /** The first position marked in {@link #parentsToCheck}. */
    private int firstParentToCheck = Integer.MAX_VALUE;

    /** Whether a node of the request is contained in a node which comes later in the request. */
    private boolean containedLate;

    /**
     * The ids to add to the classifier index, by classifier (MetaPointers are unique instances).
     * Null if the index is not kept.
     */
    private final @Nullable Map<MetaPointer, ArrayList<String>> toIndex =
        materializeClassifierIndex ? new HashMap<>() : null;

    /** Positions of the nodes of the request which are stored with a different classifier. */
    private int[] reclassified = NO_POSITIONS;

    private int reclassifiedCount;

    /**
     * Stored nodes which the node having their id as parent, which is in the request, does not
     * contain any more.
     */
    private final ArrayList<String> dropped = new ArrayList<>();

    /** Nodes to delete. */
    private final List<SerializedClassifierInstance> removed = new ArrayList<>();

    // State used while going through what a node contains

    /** What the stored version of the node contains. */
    private final ArrayList<String> storedContents = new ArrayList<>();

    /** How many elements of storedContents have been found in the node, in the same order. */
    private int storedContentsMatched;

    /** False once what the node keeps is found not to be in the order of storedContents. */
    private boolean sameOrder;

    StoreCommand(
        @Nullable List<SerializedClassifierInstance> requested, boolean creatingPartitions) {
      this(requested, creatingPartitions, null);
    }

    /**
     * @param treeParent if not null, the request must be a new tree, whose root has this parent
     */
    StoreCommand(
        @Nullable List<SerializedClassifierInstance> requested,
        boolean creatingPartitions,
        @Nullable String treeParent) {
      if (requested == null) {
        throw BulkCommandException.of(BulkMessageKind.NULL_CHUNK, "Chunk missing");
      }
      this.creatingPartitions = creatingPartitions;
      this.treeParent = treeParent;
      this.allNew = creatingPartitions || treeParent != null;
      this.nodes = requested.toArray(new SerializedClassifierInstance[0]);
      this.size = nodes.length;
      // At most half of the slots are used
      int bits = Math.max(2, 33 - Integer.numberOfLeadingZeros(Math.max(size, 1) - 1));
      if (bits > 30) {
        throw new IllegalArgumentException("Too many nodes: " + size);
      }
      this.ids = new String[size];
      this.slots = new long[1 << bits];
      this.slotShift = 32 - bits;
      this.container = new int[size];
      Arrays.fill(container, -1);
      this.stored = allNew ? null : new SerializedClassifierInstance[size];
    }

    /** The position in the request of the node with the given id, or -1. */
    private int positionOf(String id) {
      long[] slots = this.slots;
      int mask = slots.length - 1;
      int hash = id.hashCode();
      // String hash codes of similar ids are close to each other: the multiplication spreads them
      int slot = (hash * 0x9E3779B9) >>> slotShift;
      long entry;
      while ((entry = slots[slot]) != 0) {
        if ((int) (entry >>> 32) == hash && ids[(int) entry - 1].equals(id)) {
          return (int) entry - 1;
        }
        slot = (slot + 1) & mask;
      }
      return -1;
    }

    private void indexRequest() {
      long[] slots = this.slots;
      int mask = slots.length - 1;
      for (int i = 0; i < size; i++) {
        String id = nodes[i].getID();
        ids[i] = id;
        int hash = id.hashCode();
        int slot = (hash * 0x9E3779B9) >>> slotShift;
        long entry;
        while ((entry = slots[slot]) != 0) {
          if ((int) (entry >>> 32) == hash && ids[(int) entry - 1].equals(id)) {
            throw BulkCommandException.of(
                BulkMessageKind.DUPLICATE_NODE_ID,
                "Node " + id + " is sent more than once",
                "nodeId",
                id);
          }
          slot = (slot + 1) & mask;
        }
        slots[slot] = ((long) hash << 32) | (i + 1);
      }
    }

    private boolean isPartition(String id) {
      return partitionIDs.contains(id);
    }

    StoreCommand validate() {
      indexRequest();
      visitNodes();
      checkMovesAndDropped();
      checkParentsLeft();
      checkTreeRoot();
      checkMovedPartitions();
      checkCycles();
      collectRemoved();
      return this;
    }

    /**
     * Goes through the nodes of the request, once: for each node it records what it contains, it
     * checks its parent and it notes how the classifier index has to change. Each node is looked at
     * only here, so that its data is read from memory once.
     */
    private void visitNodes() {
      for (int i = 0; i < size; i++) {
        SerializedClassifierInstance node = nodes[i];
        String id = ids[i];
        SerializedClassifierInstance current = nodesByID.get(id);
        if (allNew) {
          checkIsNew(node, current);
        } else {
          stored[i] = current;
        }
        visitParent(i, node, current);
        if (toIndex != null) {
          visitClassifier(i, node, current);
        }

        storedContents.clear();
        if (current != null) {
          addContents(current, storedContents);
        }
        storedContentsMatched = 0;
        sameOrder = true;
        int droppedBefore = dropped.size();
        if (expectedPosition <= i) {
          // When a node is followed by its descendants, its first child comes right after it
          expectedPosition = i + 1;
        }

        List<SerializedContainmentValue> containments = node.getContainments();
        for (int c = 0, n = containments.size(); c < n; c++) {
          List<String> children = containments.get(c).getChildrenIds();
          for (int k = 0, m = children.size(); k < m; k++) {
            contains(i, id, current, children.get(k));
          }
        }
        List<String> annotations = node.getAnnotations();
        for (int k = 0, m = annotations.size(); k < m; k++) {
          contains(i, id, current, annotations.get(k));
        }

        if (current != null) {
          if (sameOrder) {
            for (int k = storedContentsMatched, m = storedContents.size(); k < m; k++) {
              dropped.add(storedContents.get(k));
            }
          } else {
            dropped.subList(droppedBefore, dropped.size()).clear();
            collectDroppedOfReorderedNode(node);
          }
        }
      }
    }

    /**
     * Checks the parent of a node of the request with what is known when visiting it. This is
     * enough in the usual cases: the node is contained in a node which precedes it in the request,
     * or it stays in a stored parent which is not in the request. In the other cases the parent is
     * checked after all the nodes have been visited, which is also when it is reported if wrong.
     */
    private void visitParent(
        int i, SerializedClassifierInstance node, @Nullable SerializedClassifierInstance current) {
      String parent = node.getParentNodeID();
      int containerPosition = container[i];
      String currentParent = current == null ? null : current.getParentNodeID();
      boolean right;
      if (parent == null) {
        right = containerPosition < 0 && (creatingPartitions || isPartition(ids[i]));
      } else if (containerPosition >= 0) {
        // A stored node without parent is a partition
        right = ids[containerPosition].equals(parent) && (current == null || currentParent != null);
        if (right && current != null && !parent.equals(currentParent)) {
          reparented = append(reparented, reparentedCount++, i);
        }
      } else if (treeParent != null) {
        // Not contained in a node of the new tree: it must be its root
        right = parent.equals(treeParent) && treeRoot < 0;
        if (right) {
          treeRoot = i;
        }
      } else {
        right = parent.equals(currentParent) && positionOf(parent) < 0;
      }
      if (!right) {
        markParentToCheck(i);
      }
    }

    /** Notes how the classifier index has to change for a node of the request. */
    // Identity is only a fast path before comparing the classifier keys
    @SuppressWarnings("ReferenceEquality")
    private void visitClassifier(
        int i, SerializedClassifierInstance node, @Nullable SerializedClassifierInstance current) {
      MetaPointer classifier = node.getClassifier();
      if (current != null) {
        if (current.getClassifier() == classifier
            || classifierKeyOf(current).equals(classifierKeyOf(node))) {
          return;
        }
        reclassified = append(reclassified, reclassifiedCount++, i);
      }
      ArrayList<String> ids = toIndex.get(classifier);
      if (ids == null) {
        ids = new ArrayList<>();
        toIndex.put(classifier, ids);
      }
      ids.add(this.ids[i]);
    }

    private void checkIsNew(
        SerializedClassifierInstance node, SerializedClassifierInstance current) {
      String id = node.getID();
      String parent = node.getParentNodeID();
      if (parent == null && creatingPartitions) {
        if (current != null || partitionIDs.contains(id)) {
          throw BulkCommandException.of(
              BulkMessageKind.PARTITION_ALREADY_EXISTS,
              "Partition " + id + " already exists",
              "nodeId",
              id);
        }
        newPartitions.add(id);
      } else if (current != null) {
        if (creatingPartitions && positionOf(parent) < 0) {
          throw partitionHasParentOutsideRequest(id, parent);
        }
        throw BulkCommandException.of(
            BulkMessageKind.NODE_ALREADY_EXISTS, "Node " + id + " already exists", "nodeId", id);
      }
    }

    private BulkCommandException partitionHasParentOutsideRequest(String id, String parent) {
      return BulkCommandException.of(
          BulkMessageKind.PARTITION_HAS_PARENT,
          "Partition " + id + " has parent " + parent,
          "nodeId",
          id);
    }

    /**
     * Records that the node at position {@code i} of the request, with the given id and stored as
     * {@code current}, contains {@code containedId}.
     */
    private void contains(
        int i, String id, @Nullable SerializedClassifierInstance current, String containedId) {
      int position = expectedPosition;
      if (position >= size || !ids[position].equals(containedId)) {
        position = positionOf(containedId);
      }
      if (position >= 0) {
        expectedPosition = position + 1;
        if (position == i) {
          throw BulkCommandException.of(
              BulkMessageKind.TREE_CYCLE,
              "Node " + containedId + " contains itself",
              "nodeId",
              containedId);
        }
        int previous = container[position];
        if (previous >= 0) {
          throw containedTwice(containedId, previous, i);
        }
        container[position] = i;
        if (position < i) {
          // It has been visited already, as if it were not contained in a node of the request
          containedLate = true;
          markParentToCheck(position);
        }
        if (sameOrder
            && storedContentsMatched < storedContents.size()
            && storedContents.get(storedContentsMatched).equals(containedId)) {
          // It is where it was: noting it avoids considering it among the nodes dropped
          storedContentsMatched++;
        }
        return;
      }
      // The contained node is not in the request
      ArrayList<String> storedContents = this.storedContents;
      int matched = storedContentsMatched;
      if (sameOrder
          && matched < storedContents.size()
          && storedContents.get(matched).equals(containedId)) {
        // It is where it was: as the stored tree is valid there is nothing to check
        storedContentsMatched = matched + 1;
        return;
      }
      SerializedClassifierInstance contained = nodesByID.get(containedId);
      if (contained == null) {
        throw parentMissing(
            containedId,
            "Node " + containedId + ", contained in " + id + ", is unknown (ParentMissing)");
      }
      if (allNew) {
        throw BulkCommandException.of(
            BulkMessageKind.NODE_ALREADY_EXISTS,
            "Node "
                + containedId
                + " already exists and cannot be moved into "
                + (creatingPartitions ? "new partitions" : "a new tree"),
            "nodeId",
            containedId);
      }
      if (current != null && id.equals(contained.getParentNodeID())) {
        // It was already contained in this node, in another position
        if (sameOrder) {
          int found = matched;
          int end = storedContents.size();
          while (found < end && !storedContents.get(found).equals(containedId)) {
            found++;
          }
          if (found < end) {
            // What has been skipped is not contained any more
            for (int k = matched; k < found; k++) {
              dropped.add(storedContents.get(k));
            }
            storedContentsMatched = found + 1;
          } else {
            // Either the order changed or the node is listed twice
            sameOrder = false;
          }
        }
        return;
      }
      // It is taken from another parent
      if (moves == null) {
        moves = new LinkedHashMap<>();
      }
      Move previous = moves.put(containedId, new Move(i, contained));
      if (previous != null) {
        throw containedTwice(containedId, previous.newParent, i);
      }
    }

    private BulkCommandException containedTwice(
        String id, int firstContainer, int secondContainer) {
      String first = nodes[firstContainer].getID();
      String second = nodes[secondContainer].getID();
      if (firstContainer == secondContainer) {
        return BulkCommandException.of(
            BulkMessageKind.NODE_LISTED_MORE_THAN_ONCE,
            "Node " + id + " is contained more than once in " + first,
            "nodeId",
            id,
            "parentNodeId",
            first);
      }
      return BulkCommandException.of(
          BulkMessageKind.NODE_HAS_MULTIPLE_PARENTS,
          "Node " + id + " is contained in both " + first + " and " + second,
          "nodeId",
          id,
          "parentNodeId",
          first,
          "otherParentNodeId",
          second);
    }

    /**
     * Finds what a node of the request does not contain any more, when what it keeps is not in the
     * same order as in the stored node. Here the nodes it keeps are collected in a set.
     */
    private void collectDroppedOfReorderedNode(SerializedClassifierInstance node) {
      String id = node.getID();
      List<String> contents = new ArrayList<>();
      addContents(node, contents);
      Set<String> kept = new HashSet<>();
      for (String containedId : contents) {
        SerializedClassifierInstance contained = nodesByID.get(containedId);
        if (positionOf(containedId) < 0
            && contained != null
            && id.equals(contained.getParentNodeID())
            && !kept.add(containedId)) {
          throw BulkCommandException.of(
              BulkMessageKind.NODE_LISTED_MORE_THAN_ONCE,
              "Node " + containedId + " is contained more than once in " + id,
              "nodeId",
              containedId,
              "parentNodeId",
              id);
        }
      }
      for (String containedId : storedContents) {
        if (!kept.contains(containedId)) {
          dropped.add(containedId);
        }
      }
    }

    /**
     * Checks that the stored nodes taken from their parent are not kept by it, and finds which of
     * the stored nodes that nodes of the request do not contain any more have to be deleted. On
     * return {@link #dropped} holds only the latter.
     */
    private void checkMovesAndDropped() {
      int toRelease = 0;
      if (moves != null) {
        for (Map.Entry<String, Move> entry : moves.entrySet()) {
          Move move = entry.getValue();
          String newParent = ids[move.newParent];
          String oldParent = move.node.getParentNodeID();
          if (oldParent != null && !oldParent.equals(newParent)) {
            move.oldParent = positionOf(oldParent);
            if (move.oldParent >= 0) {
              toRelease++;
            } else {
              move.removeFromOldParent = nodesByID.containsKey(oldParent);
            }
          }
        }
      }
      int kept = 0;
      for (int k = 0, n = dropped.size(); k < n; k++) {
        String id = dropped.get(k);
        if (positionOf(id) >= 0) {
          // In the request: its parent is checked with the others
          continue;
        }
        Move move = moves == null ? null : moves.get(id);
        if (move != null) {
          if (!move.released && move.oldParent >= 0) {
            move.released = true;
            toRelease--;
          }
          continue;
        }
        dropped.set(kept++, id);
      }
      dropped.subList(kept, dropped.size()).clear();
      if (toRelease != 0) {
        // The old parent of a moved node is in the request, and it still contains the node
        for (Map.Entry<String, Move> entry : moves.entrySet()) {
          Move move = entry.getValue();
          if (move.oldParent >= 0
              && !move.released
              && nodes[move.oldParent].contains(entry.getKey())) {
            throw containedTwice(
                entry.getKey(),
                Math.min(move.oldParent, move.newParent),
                Math.max(move.oldParent, move.newParent));
          }
        }
      }
    }

    /** When the request is a new tree, checks that its root has been found. */
    private void checkTreeRoot() {
      if (treeParent != null && treeRoot < 0) {
        throw BulkCommandException.of(
            BulkMessageKind.PARENT_MISMATCH,
            "No node of the new tree has parent " + treeParent,
            "parentNodeId",
            treeParent);
      }
    }

    /** Checks that no partition is taken as a child or annotation by a node of the request. */
    private void checkMovedPartitions() {
      if (moves == null) {
        return;
      }
      for (Map.Entry<String, Move> entry : moves.entrySet()) {
        String id = entry.getKey();
        if (entry.getValue().node.getParentNodeID() == null && isPartition(id)) {
          String newParent = ids[entry.getValue().newParent];
          throw BulkCommandException.of(
              BulkMessageKind.PARTITION_HAS_PARENT,
              "Partition " + id + " cannot be contained in " + newParent,
              "nodeId",
              id,
              "parentNodeId",
              newParent);
        }
      }
    }

    /** Checks the parents which could not be checked while visiting the nodes. */
    private void checkParentsLeft() {
      boolean[] parentsToCheck = this.parentsToCheck;
      if (parentsToCheck == null) {
        return;
      }
      // In the order of the request, so that the first node with a wrong parent is reported
      for (int i = firstParentToCheck; i < size; i++) {
        if (parentsToCheck[i]) {
          checkParent(i, nodes[i], stored == null ? null : stored[i]);
        }
      }
    }

    private void markParentToCheck(int position) {
      boolean[] parentsToCheck = this.parentsToCheck;
      if (parentsToCheck == null) {
        parentsToCheck = new boolean[size];
        this.parentsToCheck = parentsToCheck;
      }
      parentsToCheck[position] = true;
      if (position < firstParentToCheck) {
        firstParentToCheck = position;
      }
    }

    /** Checks that the parent of a node of the request is the node containing it. */
    private void checkParent(
        int i, SerializedClassifierInstance node, @Nullable SerializedClassifierInstance current) {
      String id = ids[i];
      String parent = node.getParentNodeID();
      int containerPosition = container[i];
      if (parent == null) {
        if (containerPosition >= 0) {
          throw partitionOrMismatch(
              creatingPartitions || isPartition(id), id, ids[containerPosition], null);
        }
        if (!creatingPartitions && !isPartition(id)) {
          throw parentMissing(id, "Node " + id + " has no parent and is not a partition");
        }
        return;
      }
      String currentParent = null;
      if (current != null) {
        currentParent = current.getParentNodeID();
        if (currentParent == null && isPartition(id)) {
          throw BulkCommandException.of(
              BulkMessageKind.PARTITION_HAS_PARENT,
              "Partition " + id + " has parent " + parent,
              "nodeId",
              id,
              "parentNodeId",
              parent);
        }
      }
      boolean sameParent = parent.equals(currentParent);
      if (containerPosition >= 0) {
        if (!ids[containerPosition].equals(parent)) {
          throw wrongParent(id, parent, ids[containerPosition]);
        }
      } else {
        // No node in the request contains it: it must already be in its parent, which must not
        // be in the request
        if (allNew || positionOf(parent) >= 0) {
          throw wrongParent(id, parent, null);
        }
        if (!sameParent) {
          SerializedClassifierInstance storedParent = nodesByID.get(parent);
          if (storedParent == null || !storedParent.contains(id)) {
            throw wrongParent(id, parent, null);
          }
        }
      }
      if (current != null && !sameParent) {
        reparented = append(reparented, reparentedCount++, i);
      }
    }

    private BulkCommandException wrongParent(String id, String parent, @Nullable String container) {
      boolean parentInRequest = positionOf(parent) >= 0;
      if (creatingPartitions && !parentInRequest) {
        return partitionHasParentOutsideRequest(id, parent);
      }
      if (!parentInRequest && !nodesByID.containsKey(parent)) {
        return parentMissing(id, "Parent " + parent + " of node " + id + " is unknown");
      }
      return partitionOrMismatch(false, id, container, parent);
    }

    /**
     * Checks that no node ends up among its own ancestors.
     *
     * <p>As the parents have been checked, and the stored tree has no cycles, a cycle either is
     * made only of new nodes, each one contained in another node of the request, or it goes through
     * a stored node which changes parent. The ancestors which are not in the request are thus
     * walked only starting from the latter nodes.
     */
    private void checkCycles() {
      boolean walkOutsideRequest = reparentedCount > 0 || moves != null;
      if (!containedLate && !walkOutsideRequest) {
        // Each node contained in a node of the request comes after it: there cannot be a cycle
        return;
      }
      // For each node of the request the number of the last walk which went through it
      int[] walked = new int[size];
      int walk = 0;
      if (walkOutsideRequest) {
        Map<String, Integer> walkedOutsideRequest = new HashMap<>();
        for (int k = 0; k < reparentedCount; k++) {
          walkUp(reparented[k], ++walk, walked, walkedOutsideRequest);
        }
        if (moves != null) {
          for (Map.Entry<String, Move> entry : moves.entrySet()) {
            walk++;
            if (walkedOutsideRequest.put(entry.getKey(), walk) == null) {
              walkUp(entry.getValue().newParent, walk, walked, walkedOutsideRequest);
            }
          }
        }
      }
      for (int i = 0; i < size; i++) {
        if (walked[i] == 0 && container[i] >= 0) {
          walkUp(i, ++walk, walked, null);
        }
      }
    }

    /**
     * Walks from a node of the request towards the root, stopping at the first node which another
     * walk went through: such node was found to have no cycles above it.
     *
     * @param walkedOutsideRequest the number of the last walk which went through each node which is
     *     not in the request, or null to stop at the first of such nodes
     */
    private void walkUp(
        int start, int walk, int[] walked, @Nullable Map<String, Integer> walkedOutsideRequest) {
      int position = start;
      while (true) {
        int previousWalk = walked[position];
        if (previousWalk == walk) {
          // Met twice by this walk: it is on a cycle
          throw treeCycle(nodes[position].getID());
        }
        if (previousWalk != 0) {
          return;
        }
        walked[position] = walk;
        if (container[position] >= 0) {
          position = container[position];
          continue;
        }
        if (walkedOutsideRequest == null) {
          return;
        }
        // The parent, if any, is not in the request: go up until a node in the request is met
        String id = nodes[position].getParentNodeID();
        position = -1;
        while (id != null) {
          position = positionOf(id);
          if (position >= 0) {
            break;
          }
          Integer previous = walkedOutsideRequest.put(id, walk);
          if (previous != null) {
            if (previous == walk) {
              throw treeCycle(id);
            }
            return;
          }
          Move move = moves == null ? null : moves.get(id);
          if (move != null) {
            position = move.newParent;
            break;
          }
          SerializedClassifierInstance node = nodesByID.get(id);
          id = node == null ? null : node.getParentNodeID();
        }
        if (position < 0) {
          return;
        }
      }
    }

    private BulkCommandException treeCycle(String id) {
      return BulkCommandException.of(
          BulkMessageKind.TREE_CYCLE,
          "Node " + id + " would be among its own ancestors",
          "nodeId",
          id);
    }

    /**
     * Collects the nodes to delete: the nodes which are not contained any more by a node of the
     * request, with all they contain, apart from what is moved elsewhere.
     */
    private void collectRemoved() {
      for (int k = 0, n = dropped.size(); k < n; k++) {
        SerializedClassifierInstance node = nodesByID.get(dropped.get(k));
        if (node != null) {
          removed.add(node);
        }
      }
      // The part of the list from next on is the queue of the nodes whose contents are to be
      // deleted
      int next = 0;
      ArrayList<String> contents = storedContents;
      while (next < removed.size()) {
        SerializedClassifierInstance node = removed.get(next++);
        contents.clear();
        addContents(node, contents);
        for (int k = 0, n = contents.size(); k < n; k++) {
          String id = contents.get(k);
          int position = positionOf(id);
          if (position >= 0) {
            if (container[position] >= 0) {
              // Moved elsewhere
              continue;
            }
            throw parentMissing(id, "Node " + id + " is placed under a deleted node");
          }
          if (moves != null && moves.containsKey(id)) {
            continue;
          }
          SerializedClassifierInstance contained = nodesByID.get(id);
          if (contained != null) {
            removed.add(contained);
          }
        }
      }
    }

    /** Applies the validated command. This is not expected to fail. */
    void apply() {
      if (undoLog != null) {
        recordUndo();
      }
      if (moves != null) {
        for (Map.Entry<String, Move> entry : moves.entrySet()) {
          Move move = entry.getValue();
          if (move.removeFromOldParent) {
            removeContainedNode(move.node.getParentNodeID(), entry.getKey());
          }
          move.node.setParentNodeID(nodes[move.newParent].getID());
        }
      }
      for (int k = 0; k < reparentedCount; k++) {
        // When the old parent is in the request it does not contain the node any more
        String id = nodes[reparented[k]].getID();
        String oldParent = stored[reparented[k]].getParentNodeID();
        if (oldParent != null && positionOf(oldParent) < 0 && nodesByID.containsKey(oldParent)) {
          removeContainedNode(oldParent, id);
        }
      }
      if (toIndex != null) {
        for (int k = 0; k < reclassifiedCount; k++) {
          indexRemove(stored[reclassified[k]]);
        }
        for (Map.Entry<MetaPointer, ArrayList<String>> entry : toIndex.entrySet()) {
          MetaPointer classifier = entry.getKey();
          ClassifierKey key = new ClassifierKey(classifier.getLanguage(), classifier.getKey());
          List<String> indexed = classifierIndex.get(key);
          if (indexed == null) {
            classifierIndex.put(key, entry.getValue());
          } else {
            indexed.addAll(entry.getValue());
          }
        }
      }
      // putAll sizes the map once for all the nodes, instead of growing it one step at a time
      nodesByID.putAll(new NodesById(ids, nodes));
      partitionIDs.addAll(newPartitions);
      for (int i = 0, n = removed.size(); i < n; i++) {
        nodesByID.remove(removed.get(i).getID());
      }
      indexRemoveAll(removed);
    }

    /** Records in the undo log the nodes and the partitions about to be changed by apply. */
    private void recordUndo() {
      if (moves != null) {
        for (Map.Entry<String, Move> entry : moves.entrySet()) {
          Move move = entry.getValue();
          willChange(move.node);
          SerializedClassifierInstance oldParent = nodesByID.get(move.node.getParentNodeID());
          if (oldParent != null) {
            willChange(oldParent);
          }
        }
      }
      for (int k = 0; k < reparentedCount; k++) {
        String oldParent = stored[reparented[k]].getParentNodeID();
        SerializedClassifierInstance oldParentNode =
            oldParent == null ? null : nodesByID.get(oldParent);
        if (oldParentNode != null) {
          willChange(oldParentNode);
        }
      }
      for (int i = 0; i < size; i++) {
        willStore(ids[i]);
      }
      for (int i = 0, n = removed.size(); i < n; i++) {
        willRemove(removed.get(i));
      }
      if (!newPartitions.isEmpty()) {
        willChangePartitions();
      }
    }
  }

  private static final int[] NO_POSITIONS = new int[0];

  /** Sets the element at the given index of the array, which is replaced if it is too small. */
  private static int[] append(int[] array, int index, int value) {
    if (index == array.length) {
      array = Arrays.copyOf(array, Math.max(8, index * 2));
    }
    array[index] = value;
    return array;
  }

  /**
   * Nodes seen as a map from their ids. It can only be iterated, which is what is needed to pass it
   * to {@link Map#putAll}, and the entries it returns are valid only until the next one is asked
   * for.
   */
  private static final class NodesById extends AbstractMap<String, SerializedClassifierInstance> {
    private final String[] ids;
    private final SerializedClassifierInstance[] nodes;

    NodesById(String[] ids, SerializedClassifierInstance[] nodes) {
      this.ids = ids;
      this.nodes = nodes;
    }

    @Override
    public int size() {
      return nodes.length;
    }

    @Override
    public Set<Entry<String, SerializedClassifierInstance>> entrySet() {
      return new AbstractSet<Entry<String, SerializedClassifierInstance>>() {
        @Override
        public int size() {
          return nodes.length;
        }

        @Override
        public Iterator<Entry<String, SerializedClassifierInstance>> iterator() {
          return new NodeEntries(ids, nodes);
        }
      };
    }
  }

  /** Iterates over nodes as map entries: the iterator itself is the current entry. */
  private static final class NodeEntries
      implements Iterator<Map.Entry<String, SerializedClassifierInstance>>,
          Map.Entry<String, SerializedClassifierInstance> {
    private final String[] ids;
    private final SerializedClassifierInstance[] nodes;
    private int next;

    NodeEntries(String[] ids, SerializedClassifierInstance[] nodes) {
      this.ids = ids;
      this.nodes = nodes;
    }

    @Override
    public boolean hasNext() {
      return next < nodes.length;
    }

    @Override
    public Map.Entry<String, SerializedClassifierInstance> next() {
      if (next >= nodes.length) {
        throw new NoSuchElementException();
      }
      next++;
      return this;
    }

    @Override
    public String getKey() {
      return ids[next - 1];
    }

    @Override
    public SerializedClassifierInstance getValue() {
      return nodes[next - 1];
    }

    @Override
    public SerializedClassifierInstance setValue(SerializedClassifierInstance value) {
      throw new UnsupportedOperationException();
    }
  }

  /** Adds to the list the ids of the children and of the annotations of the node. */
  private static void addContents(SerializedClassifierInstance node, List<String> contents) {
    List<SerializedContainmentValue> containments = node.getContainments();
    for (int c = 0, n = containments.size(); c < n; c++) {
      contents.addAll(containments.get(c).getChildrenIds());
    }
    contents.addAll(node.getAnnotations());
  }

  private static BulkCommandException partitionOrMismatch(
      boolean isPartition, String id, String container, String parent) {
    if (isPartition) {
      return BulkCommandException.of(
          BulkMessageKind.PARTITION_HAS_PARENT,
          "Partition " + id + " cannot be contained in " + container,
          "nodeId",
          id,
          "parentNodeId",
          container);
    }
    return BulkCommandException.of(
        BulkMessageKind.PARENT_MISMATCH,
        "Node "
            + id
            + " has parent "
            + parent
            + " but it is contained in "
            + container
            + " (a parent must contain its children)",
        "nodeId",
        id,
        "parentNodeId",
        String.valueOf(parent),
        "containerNodeId",
        String.valueOf(container));
  }

  /**
   * Retrieves the nodes with the given ids, down to the given depth. Unknown ids are reported in
   * the result instead of failing the command.
   *
   * @throws BulkCommandException if the depth limit is negative
   */
  RetrieveResult retrieveReportingUnknown(List<String> ids, int depthLimit) {
    if (depthLimit < 0) {
      throw BulkCommandException.of(
          BulkMessageKind.DEPTH_LIMIT_INCORRECT,
          "The depth limit must be >= 0, but it is " + depthLimit,
          "depthLimit",
          String.valueOf(depthLimit));
    }
    List<SerializedClassifierInstance> nodes = new ArrayList<>();
    List<String> unknown = Collections.emptyList();
    for (String id : ids) {
      SerializedClassifierInstance node = nodesByID.get(id);
      if (node != null) {
        retrieve(node, depthLimit, nodes);
      } else {
        if (unknown.isEmpty()) {
          unknown = new ArrayList<>();
        }
        unknown.add(id);
      }
    }
    return new RetrieveResult(nodes, unknown);
  }

  void retrieve(String nodeId, int limit, List<SerializedClassifierInstance> retrieved) {
    SerializedClassifierInstance node = nodesByID.get(nodeId);
    if (node == null) {
      throw new IllegalArgumentException("Node with id " + nodeId + " cannot be found");
    }
    retrieve(node, limit, retrieved);
  }

  /**
   * Adds to the list the node and what it contains, down to the given depth: first the node, then
   * its children with their contents, then its annotations with their contents.
   */
  private void retrieve(
      SerializedClassifierInstance node, int limit, List<SerializedClassifierInstance> retrieved) {
    retrieved.add(node);
    if (limit > 0) {
      List<SerializedContainmentValue> containments = node.getContainments();
      for (int c = 0, n = containments.size(); c < n; c++) {
        List<String> children = containments.get(c).getChildrenIds();
        for (int i = 0, m = children.size(); i < m; i++) {
          try {
            retrieve(children.get(i), limit - 1, retrieved);
          } catch (Exception e) {
            throw new RuntimeException("Unable to retrieve child of " + node, e);
          }
        }
      }
      List<String> annotations = node.getAnnotations();
      for (int i = 0, m = annotations.size(); i < m; i++) {
        try {
          retrieve(annotations.get(i), limit - 1, retrieved);
        } catch (Exception e) {
          throw new RuntimeException("Unable to retrieve annotation of " + node, e);
        }
      }
    }
  }

  /** This is intended for debugging purposes. It checks if the data is consistent. */
  public @NotNull ValidationResult checkConsistency() {
    ValidationResult result = new ValidationResult();

    // Check for invalid node IDs
    for (String nodeId : nodesByID.keySet()) {
      if (!IdUtils.isValidID(nodeId)) {
        result.addError("Invalid node id: " + nodeId);
      }
    }

    // Check for duplicate node IDs (this is already guaranteed by using HashMap, but good to be
    // explicit)
    // No need for additional check since HashMap ensures uniqueness

    // Ensuring that containments and annotations are the inverse of parent relationships
    Map<String, Set<String>> containedNodes = new HashMap<>();
    for (SerializedClassifierInstance node : nodesByID.values()) {
      for (SerializedContainmentValue containmentValue : node.getContainments()) {
        for (String childId : containmentValue.getChildrenIds()) {
          // Verifying nodes do not appear in multiple containments or annotations
          String newPlacement = node.getID() + " at " + containmentValue.getMetaPointer();
          if (containedNodes.containsKey(childId)) {
            result.addError(
                childId
                    + " is listed in multiple places: "
                    + containedNodes.get(childId)
                    + " and now "
                    + newPlacement);
          } else {
            containedNodes.put(childId, new HashSet<>(Arrays.asList(newPlacement)));
          }
          SerializedClassifierInstance child = nodesByID.get(childId);
          if (child != null && !child.getParentNodeID().equals(node.getID())) {
            result.addError(
                childId
                    + " is listed as child of "
                    + node.getID()
                    + " but it has "
                    + child.getParentNodeID()
                    + " as parent");
          }
        }
      }
      for (String annotationId : node.getAnnotations()) {
        // Verifying nodes do not appear in multiple containments or annotations
        String newPlacement = node.getID() + " among annotations";
        if (containedNodes.containsKey(annotationId)) {
          result.addError(
              annotationId
                  + " is listed in multiple places: "
                  + containedNodes.get(annotationId)
                  + " and now "
                  + newPlacement);
        } else {
          containedNodes.put(annotationId, new HashSet<>(Arrays.asList(newPlacement)));
        }
        SerializedClassifierInstance annotation = nodesByID.get(annotationId);
        if (annotationId != null
            && annotation != null
            && !Objects.equals(annotation.getParentNodeID(), node.getID())) {
          result.addError(
              annotationId
                  + " is listed as an annotation of "
                  + node.getID()
                  + " but it has "
                  + annotation.getParentNodeID()
                  + "as parent ");
        }
      }

      if (node.getParentNodeID() != null) {
        SerializedClassifierInstance parent = nodesByID.get(node.getParentNodeID());
        if (parent != null && !parent.contains(node.getID())) {
          String msg =
              node.getID()
                  + " lists as parent "
                  + node.getParentNodeID()
                  + " but such parent does not contain it. It contains these children: "
                  + parent.getChildren().stream().collect(Collectors.joining(", "));
          if (!node.getAnnotations().isEmpty()) {
            msg +=
                " and these annotations: "
                    + node.getAnnotations().stream().collect(Collectors.joining(", "));
          }
          result.addError(msg);
        }
      }
    }

    return result;
  }
}
