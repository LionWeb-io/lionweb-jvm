package io.lionweb.validation;

import io.lionweb.LionWebVersion;
import io.lionweb.serialization.data.*;
import io.lionweb.utils.IdUtils;
import java.util.*;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Validate a generic chunk, which may contain part of a partition, an entire partition, or perhaps
 * multiple partitions.
 *
 * <p>The following aspects are verified:
 *
 * <ul>
 *   <li>the serialization format version, when specified, is a known one
 *   <li>the languages listed in the chunk are well-formed and correspond exactly to the languages
 *       used in the chunk
 *   <li>all metapointers are complete and well-formed (language and key are valid identifiers,
 *       version is not empty)
 *   <li>node IDs, as well as IDs used to refer to parents, children, annotations, and reference
 *       targets, are valid
 *   <li>there are no duplicate node IDs
 *   <li>no node uses the same feature metapointer more than once
 *   <li>containments and annotations are the inverse of parent relationships
 *   <li>no node appears in multiple containments or annotations
 *   <li>there are no cycles in the containment hierarchy
 * </ul>
 *
 * <p>Children and annotations listed by a node do not need to be present in the chunk, as the
 * specification allows them to be outside the processed document. Use {@link
 * PartitionChunkValidator} to validate a chunk representing an entire partition.
 *
 * <p>Besides validating a {@link SerializationChunk} already in memory, with {@link
 * #validate(SerializationChunk)}, a chunk can be validated one node at a time with {@link
 * #startValidation()}. In that case only the IDs of the nodes, of their parents and of the nodes
 * they contain are kept in memory, not the nodes themselves.
 *
 * <pre>{@code
 * ChunkValidator.Session session = new ChunkValidator().startValidation();
 * session.setSerializationFormatVersion(version);
 * languages.forEach(session::addLanguage);
 * nodes.forEach(session::addNode); // e.g., as they are read
 * ValidationResult result = session.finish();
 * }</pre>
 */
public class ChunkValidator extends Validator<SerializationChunk> {

  private static final Set<String> KNOWN_SERIALIZATION_FORMAT_VERSIONS = new HashSet<>();

  static {
    for (LionWebVersion lionWebVersion : LionWebVersion.values()) {
      KNOWN_SERIALIZATION_FORMAT_VERSIONS.add(lionWebVersion.getVersionString());
    }
  }

  @Override
  public @Nonnull ValidationResult validate(@Nonnull SerializationChunk chunk) {
    Objects.requireNonNull(chunk, "chunk should not be null");
    List<SerializedClassifierInstance> nodes = chunk.getClassifierInstances();
    Session session = new Session(nodes.size(), chunk);
    session.setSerializationFormatVersion(chunk.getSerializationFormatVersion());
    for (LanguageVersion language : chunk.getLanguages()) {
      session.addLanguage(language);
    }
    for (SerializedClassifierInstance node : nodes) {
      session.addNode(node);
    }
    return session.finish();
  }

  /**
   * Start validating a chunk one node at a time, without having the whole chunk in memory. The
   * serialization format version, the languages and the nodes can be passed to the returned session
   * in any order, each of them only once; {@link Session#finish()} then completes the validation
   * and returns its result.
   *
   * <p>The session does not retain the nodes it is given: for each node it keeps only its ID, the
   * ID of its parent and where it is listed as child or annotation, which is what the checks
   * involving more than one node need. The issues found are the same ones {@link
   * #validate(SerializationChunk)} reports for a chunk with the same content.
   *
   * @throws UnsupportedOperationException if this validator overrides the deprecated {@link
   *     #additionalChecks(SerializationChunk, Map, ValidationResult)}, which needs the whole chunk:
   *     such a validator can only be used with {@link #validate(SerializationChunk)}.
   */
  public @Nonnull Session startValidation() {
    if (overridesLegacyAdditionalChecks()) {
      throw new UnsupportedOperationException(
          getClass().getName()
              + " overrides additionalChecks(SerializationChunk, Map, ValidationResult), which needs"
              + " the whole chunk: it can only validate chunks with validate(SerializationChunk)."
              + " Override additionalChecks(ChunkValidator.Session, ValidationResult) instead to"
              + " validate chunks one node at a time");
    }
    return new Session(0, null);
  }

  /**
   * Hook for subclasses to perform further checks, after the ones done by this class. It is invoked
   * by {@link Session#finish()}, when all the nodes have been examined.
   *
   * <p>For compatibility, when the chunk is validated with {@link #validate(SerializationChunk)}
   * and a subclass overrides the deprecated {@link #additionalChecks(SerializationChunk, Map,
   * ValidationResult)}, the default implementation invokes it.
   *
   * @param session the session being finished, which can be queried about the nodes it examined.
   */
  protected void additionalChecks(
      @Nonnull Session session, @Nonnull ValidationResult validationResult) {
    if (session.chunk != null && overridesLegacyAdditionalChecks()) {
      additionalChecks(session.chunk, nodesByID(session.chunk), validationResult);
    }
  }

  /**
   * Hook for subclasses to perform further checks, after the ones done by this class. It is invoked
   * only when the chunk is validated with {@link #validate(SerializationChunk)}, and only if a
   * subclass overrides it; validators overriding it cannot be used with {@link #startValidation()}.
   *
   * @param nodesByID the nodes of the chunk, indexed by ID (the first node is kept for duplicate
   *     IDs). It should not be modified.
   * @deprecated override {@link #additionalChecks(Session, ValidationResult)}, which does not need
   *     the whole chunk to be in memory.
   */
  @Deprecated
  protected void additionalChecks(
      @Nonnull SerializationChunk chunk,
      @Nonnull Map<String, SerializedClassifierInstance> nodesByID,
      @Nonnull ValidationResult validationResult) {}

  /**
   * Whether the deprecated {@link #additionalChecks(SerializationChunk, Map, ValidationResult)} is
   * overridden by a class other than the validators of this package.
   */
  final boolean overridesLegacyAdditionalChecks() {
    return OVERRIDES_LEGACY_ADDITIONAL_CHECKS.get(getClass());
  }

  private static final ClassValue<Boolean> OVERRIDES_LEGACY_ADDITIONAL_CHECKS =
      new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
          for (Class<?> c = type;
              c != ChunkValidator.class && c != PartitionChunkValidator.class;
              c = c.getSuperclass()) {
            try {
              c.getDeclaredMethod(
                  "additionalChecks", SerializationChunk.class, Map.class, ValidationResult.class);
              return true;
            } catch (NoSuchMethodException e) {
              // Not declared here: look in the superclass
            }
          }
          return false;
        }
      };

  private static @Nonnull Map<String, SerializedClassifierInstance> nodesByID(
      @Nonnull SerializationChunk chunk) {
    List<SerializedClassifierInstance> nodes = chunk.getClassifierInstances();
    Map<String, SerializedClassifierInstance> nodesByID = new HashMap<>(capacityFor(nodes.size()));
    for (SerializedClassifierInstance node : nodes) {
      nodesByID.putIfAbsent(node.getID(), node);
    }
    return nodesByID;
  }

  /**
   * The validation of a chunk whose content is passed piece by piece. Obtained from {@link
   * ChunkValidator#startValidation()}. It is not thread-safe.
   */
  public final class Session {
    private final ValidationResult validationResult = new ValidationResult();

    /**
     * The parent of each node examined, indexed by node ID; the parent is null for roots. For
     * duplicate IDs the first node is kept. The insertion order makes the reported cycles
     * deterministic.
     */
    private final Map<String, String> parents;

    /** ID and parent of the nodes with an ID already used by a previous node. */
    private final List<String[]> duplicates = new ArrayList<>();

    /** The IDs of the nodes without parent, including the ones with duplicate IDs. */
    private final Set<String> roots =
        new TreeSet<>(Comparator.nullsFirst(Comparator.naturalOrder()));

    private final Placements placements;
    private final List<LanguageVersion> declaredLanguages = new ArrayList<>();
    private final Set<LanguageVersion> usedLanguages = new HashSet<>();
    private @Nullable String lastUsedLanguage;
    private @Nullable String lastUsedVersion;
    private boolean anyLanguageUsed = false;

    /** The feature metapointers of the node being examined: the first featureCount elements. */
    private MetaPointer[] features = new MetaPointer[8];

    private int featureCount = 0;
    private boolean serializationFormatVersionSet = false;
    private boolean finished = false;

    /** The chunk validated, when validating with {@link #validate(SerializationChunk)}. */
    private final @Nullable SerializationChunk chunk;

    private Session(int expectedSize, @Nullable SerializationChunk chunk) {
      this.chunk = chunk;
      parents = new LinkedHashMap<>(capacityFor(expectedSize));
      placements = new Placements(expectedSize);
    }

    /**
     * Check the serialization format version of the chunk. A null version, or not calling this
     * method at all, is accepted.
     */
    public @Nonnull Session setSerializationFormatVersion(
        @Nullable String serializationFormatVersion) {
      ensureNotFinished();
      if (serializationFormatVersionSet) {
        throw new IllegalStateException("The serialization format version has already been set");
      }
      serializationFormatVersionSet = true;
      if (serializationFormatVersion != null
          && !KNOWN_SERIALIZATION_FORMAT_VERSIONS.contains(serializationFormatVersion)) {
        validationResult.addError(
            "Unknown serialization format version: " + serializationFormatVersion);
      }
      return this;
    }

    /** Check a language declared in the chunk is well-formed. */
    public @Nonnull Session addLanguage(@Nonnull LanguageVersion language) {
      Objects.requireNonNull(language, "language should not be null");
      ensureNotFinished();
      if (language.getKey() == null || language.getVersion() == null) {
        validationResult.addError(
            "Invalid language: both key and version should be specified, found "
                + formatLanguage(language));
      } else if (!IdUtils.isValidID(language.getKey()) || language.getVersion().isEmpty()) {
        validationResult.addError(
            "Invalid language: the key should be a valid identifier and the version should not be"
                + " empty, found "
                + formatLanguage(language));
      }
      declaredLanguages.add(language);
      return this;
    }

    /**
     * Check a node of the chunk. The checks involving other nodes are done as soon as the nodes
     * involved have been examined, or when the session is finished. The node is not retained.
     */
    public @Nonnull Session addNode(@Nonnull SerializedClassifierInstance node) {
      Objects.requireNonNull(node, "node should not be null");
      ensureNotFinished();
      String id = node.getID();
      String parentID = node.getParentNodeID();
      // Verifying IDs are valid
      if (!IdUtils.isValidID(id)) {
        validationResult.addError("Invalid node id: " + id, id);
      }
      if (parents.containsKey(id)) {
        // Verifying there are no duplicate node ids
        validationResult.addError("Duplicate node id: " + id, id);
        duplicates.add(new String[] {id, parentID});
      } else {
        parents.put(id, parentID);
        // Ensuring that containments and annotations seen so far are the inverse of the parent
        placements.checkContainersOf(id, parentID, validationResult);
      }
      if (parentID == null) {
        roots.add(id);
      }

      checkClassifier(node);
      // Indexed loops: they do not allocate iterators, which matters as this runs for every node
      featureCount = 0;
      List<SerializedContainmentValue> containments = node.getContainments();
      for (int i = 0; i < containments.size(); i++) {
        SerializedContainmentValue containmentValue = containments.get(i);
        MetaPointer containment = containmentValue.getMetaPointer();
        checkFeatureMetaPointer(node, containment);
        List<String> childrenIds = containmentValue.getChildrenIds();
        if (!childrenIds.isEmpty()) {
          // Shared by all the children of the containment, to keep memory usage low
          Placement placement = new Placement(id, false, containment);
          for (int j = 0; j < childrenIds.size(); j++) {
            checkContained(placement, childrenIds.get(j));
          }
        }
      }
      List<SerializedReferenceValue> references = node.getReferences();
      for (int i = 0; i < references.size(); i++) {
        SerializedReferenceValue referenceValue = references.get(i);
        checkFeatureMetaPointer(node, referenceValue.getMetaPointer());
        List<SerializedReferenceValue.Entry> entries = referenceValue.getValue();
        for (int j = 0; j < entries.size(); j++) {
          String target = entries.get(j).getReference();
          if (target != null && !IdUtils.isValidID(target)) {
            validationResult.addError(
                "Node " + id + " has an invalid reference target id: " + target, id);
          }
        }
      }
      List<SerializedPropertyValue> properties = node.getProperties();
      for (int i = 0; i < properties.size(); i++) {
        checkFeatureMetaPointer(node, properties.get(i).getMetaPointer());
      }
      List<String> annotations = node.getAnnotations();
      if (!annotations.isEmpty()) {
        Placement placement = new Placement(id, true, null);
        for (int i = 0; i < annotations.size(); i++) {
          checkContained(placement, annotations.get(i));
        }
      }
      checkParentID(node, validationResult);
      return this;
    }

    private void checkClassifier(@Nonnull SerializedClassifierInstance node) {
      MetaPointer classifier = node.getClassifier();
      if (classifier == null) {
        validationResult.addError("Node " + node.getID() + " has no classifier", node.getID());
      } else {
        checkMetaPointer(node, classifier, "classifier", validationResult);
        registerUsedLanguage(classifier);
      }
    }

    private void checkFeatureMetaPointer(
        @Nonnull SerializedClassifierInstance node, @Nullable MetaPointer metaPointer) {
      if (metaPointer == null) {
        validationResult.addError(
            "Node " + node.getID() + " has a feature without metapointer", node.getID());
        return;
      }
      checkMetaPointer(node, metaPointer, "feature", validationResult);
      registerUsedLanguage(metaPointer);
      // Nodes have few features: a linear scan of an array is cheaper than a set, and allocates
      // nothing
      for (int i = 0; i < featureCount; i++) {
        if (features[i].equals(metaPointer)) {
          validationResult.addError(
              "Node " + node.getID() + " has duplicate feature metapointer: " + metaPointer,
              node.getID());
          return;
        }
      }
      if (featureCount == features.length) {
        features = Arrays.copyOf(features, featureCount * 2);
      }
      features[featureCount++] = metaPointer;
    }

    /**
     * Record the language of a metapointer. Consecutive metapointers usually belong to the same
     * language, so we avoid creating a LanguageVersion when it is the same as the previous one.
     */
    private void registerUsedLanguage(@Nonnull MetaPointer metaPointer) {
      String language = metaPointer.getLanguage();
      String version = metaPointer.getVersion();
      if (anyLanguageUsed
          && Objects.equals(language, lastUsedLanguage)
          && Objects.equals(version, lastUsedVersion)) {
        return;
      }
      usedLanguages.add(metaPointer.getLanguageVersion());
      anyLanguageUsed = true;
      lastUsedLanguage = language;
      lastUsedVersion = version;
    }

    /**
     * Complete the checks that need all the nodes and return the result of the validation. The
     * session cannot be used anymore afterwards.
     */
    public @Nonnull ValidationResult finish() {
      ensureNotFinished();
      checkUsedLanguages();
      checkParentsContainTheirNodes();
      checkCycles();
      additionalChecks(this, validationResult);
      finished = true;
      return validationResult;
    }

    /** Whether a node with the given ID has been examined. */
    public boolean containsNode(@Nullable String id) {
      return parents.containsKey(id);
    }

    /**
     * The IDs listed as children or annotations by the nodes examined, whether such nodes have been
     * examined or not. The returned set is not modifiable.
     */
    public @Nonnull Set<String> getContainedNodeIDs() {
      return placements.containedIds();
    }

    /** The IDs of the nodes examined that have no parent, in ascending order. Not modifiable. */
    public @Nonnull Set<String> getRootIDs() {
      return Collections.unmodifiableSet(roots);
    }

    private void ensureNotFinished() {
      if (finished) {
        throw new IllegalStateException("The validation session has already been finished");
      }
    }

    private void checkContained(@Nonnull Placement placement, @Nullable String containedId) {
      if (!IdUtils.isValidID(containedId)) {
        validationResult.addError(
            "Node "
                + placement.containerId
                + " has an invalid "
                + (placement.asAnnotation ? "annotation" : "child")
                + " id: "
                + containedId,
            placement.containerId);
      }
      // Verifying nodes do not appear in multiple containments or annotations
      placements.register(containedId, placement, validationResult);
      // Ensuring that containments and annotations are the inverse of parent relationships. If the
      // contained node has not been examined yet, this is checked when it is
      String parentID = parents.get(containedId);
      if (parentID != null || parents.containsKey(containedId)) {
        placement.checkIsParentOf(containedId, parentID, validationResult);
      }
    }

    private void checkUsedLanguages() {
      Set<LanguageVersion> declared = new HashSet<>(declaredLanguages);
      if (usedLanguages.equals(declared)) {
        return;
      }
      Set<String> extraLanguages = new TreeSet<>();
      for (LanguageVersion language : declared) {
        if (!usedLanguages.contains(language)) {
          extraLanguages.add(formatLanguage(language));
        }
      }

      Set<String> missingLanguages = new TreeSet<>();
      for (LanguageVersion language : usedLanguages) {
        if (!declared.contains(language)) {
          missingLanguages.add(formatLanguage(language));
        }
      }

      validationResult.addError(
          "We expected these used languages: "
              + usedLanguages
              + " and we found "
              + declaredLanguages
              + ". Extra languages: "
              + String.join(", ", extraLanguages)
              + ". Missing languages: "
              + String.join(", ", missingLanguages));
    }

    /** Ensuring that parent relationships are the inverse of containments and annotations. */
    private void checkParentsContainTheirNodes() {
      for (Map.Entry<String, String> entry : parents.entrySet()) {
        checkParentContains(entry.getKey(), entry.getValue());
      }
      for (String[] duplicate : duplicates) {
        checkParentContains(duplicate[0], duplicate[1]);
      }
    }

    private void checkParentContains(@Nullable String id, @Nullable String parentID) {
      if (id == null || parentID == null || !parents.containsKey(parentID)) {
        return;
      }
      if (!placements.isContainedBy(id, parentID)) {
        validationResult.addError(
            id + " list as parent " + parentID + " but such parent does not contain it", id);
      }
    }

    /**
     * Verify that, following the parent relationships of the nodes examined, we never get back to a
     * node already visited. Self-parenting is reported separately.
     */
    private void checkCycles() {
      // IDs of nodes for which we have already established whether they are part of a cycle
      Set<String> explored = new HashSet<>(capacityFor(parents.size()));
      Set<String> reportedInCycle = new HashSet<>();
      List<String> path = new ArrayList<>();
      Set<String> onPath = new HashSet<>();
      for (String id : parents.keySet()) {
        if (id == null || explored.contains(id)) {
          continue;
        }
        path.clear();
        onPath.clear();
        String current = id;
        while (current != null && !explored.contains(current) && onPath.add(current)) {
          path.add(current);
          current = parents.get(current);
        }
        if (current != null && onPath.contains(current)) {
          List<String> cycle = path.subList(path.indexOf(current), path.size());
          // Self-parenting is reported elsewhere
          if (cycle.size() > 1 && reportedInCycle.addAll(cycle)) {
            validationResult.addError(
                "Cycle in the containment hierarchy: " + String.join(" -> ", cycle), current);
          }
        }
        explored.addAll(path);
      }
    }
  }

  private static void checkMetaPointer(
      @Nonnull SerializedClassifierInstance node,
      @Nonnull MetaPointer metaPointer,
      @Nonnull String role,
      @Nonnull ValidationResult validationResult) {
    if (metaPointer.getLanguage() == null
        || metaPointer.getVersion() == null
        || metaPointer.getKey() == null) {
      validationResult.addError(
          "Node "
              + node.getID()
              + " has an incomplete "
              + role
              + " metapointer: "
              + metaPointer
              + ". Language, version, and key should all be specified",
          node.getID());
    } else if (!IdUtils.isValidID(metaPointer.getLanguage())
        || !IdUtils.isValidID(metaPointer.getKey())
        || metaPointer.getVersion().isEmpty()) {
      validationResult.addError(
          "Node "
              + node.getID()
              + " has an invalid "
              + role
              + " metapointer: "
              + metaPointer
              + ". Language and key should be valid identifiers, version should not be empty",
          node.getID());
    }
  }

  private static void checkParentID(
      @Nonnull SerializedClassifierInstance node, @Nonnull ValidationResult validationResult) {
    String parentID = node.getParentNodeID();
    if (parentID != null) {
      if (!IdUtils.isValidID(parentID)) {
        validationResult.addError(
            "Node " + node.getID() + " has an invalid parent id: " + parentID, node.getID());
      }
      if (parentID.equals(node.getID())) {
        validationResult.addError("Node " + node.getID() + " lists itself as parent", node.getID());
      }
    }
  }

  /** A place where a node is listed: a containment or the annotations of another node. */
  private static final class Placement {
    private final @Nullable String containerId;
    private final boolean asAnnotation;
    private final @Nullable MetaPointer containment;

    Placement(
        @Nullable String containerId, boolean asAnnotation, @Nullable MetaPointer containment) {
      this.containerId = containerId;
      this.asAnnotation = asAnnotation;
      this.containment = containment;
    }

    void checkIsParentOf(
        @Nullable String containedId,
        @Nullable String parentID,
        @Nonnull ValidationResult validationResult) {
      if (!Objects.equals(parentID, containerId)) {
        validationResult.addError(
            containedId
                + (asAnnotation ? " is listed as an annotation of " : " is listed as child of ")
                + containerId
                + " but it has as parent "
                + parentID,
            containerId);
      }
    }

    @Override
    public String toString() {
      return asAnnotation ? containerId + " among annotations" : containerId + " at " + containment;
    }
  }

  /**
   * Keeps track of where each node is listed as child or annotation. Only the first placement is
   * stored in the common case of a node listed only once.
   */
  private static final class Placements {
    private final Map<String, Placement> firstPlacements;
    private final Map<String, List<Placement>> otherPlacements = new HashMap<>();

    Placements(int expectedSize) {
      firstPlacements = new HashMap<>(capacityFor(expectedSize));
    }

    @Nonnull
    Set<String> containedIds() {
      return Collections.unmodifiableSet(firstPlacements.keySet());
    }

    boolean isContainedBy(@Nonnull String containedId, @Nonnull String containerId) {
      Placement first = firstPlacements.get(containedId);
      if (first == null) {
        return false;
      }
      if (containerId.equals(first.containerId)) {
        return true;
      }
      List<Placement> others = otherPlacements.get(containedId);
      if (others != null) {
        for (Placement placement : others) {
          if (containerId.equals(placement.containerId)) {
            return true;
          }
        }
      }
      return false;
    }

    /** Check the parent of a node against the places where it has been listed so far. */
    void checkContainersOf(
        @Nullable String containedId,
        @Nullable String parentID,
        @Nonnull ValidationResult validationResult) {
      Placement first = firstPlacements.get(containedId);
      if (first == null) {
        return;
      }
      first.checkIsParentOf(containedId, parentID, validationResult);
      List<Placement> others = otherPlacements.get(containedId);
      if (others != null) {
        for (Placement placement : others) {
          placement.checkIsParentOf(containedId, parentID, validationResult);
        }
      }
    }

    void register(
        @Nullable String containedId,
        @Nonnull Placement placement,
        @Nonnull ValidationResult validationResult) {
      Placement first = firstPlacements.putIfAbsent(containedId, placement);
      if (first == null) {
        return;
      }
      List<Placement> others = otherPlacements.computeIfAbsent(containedId, k -> new ArrayList<>());
      Set<String> previous = new LinkedHashSet<>();
      previous.add(first.toString());
      for (Placement other : others) {
        previous.add(other.toString());
      }
      validationResult.addError(
          containedId + " is listed in multiple places: " + previous + " and now " + placement,
          containedId);
      others.add(placement);
    }
  }

  /** Initial capacity of a hash-based collection meant to hold the given number of elements. */
  private static int capacityFor(int expectedSize) {
    return Math.max(16, (int) (expectedSize / 0.75f) + 1);
  }

  private static @Nonnull String formatLanguage(@Nonnull LanguageVersion language) {
    return language.getKey() + "/" + language.getVersion();
  }
}
