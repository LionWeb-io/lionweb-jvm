package io.lionweb.client.inmemory;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.*;
import io.lionweb.client.delta.DeltaChannel;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.Node;
import io.lionweb.serialization.AbstractSerialization;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.validation.ValidationResult;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * An InMemoryServer is useful for testing and as a replacement for a proper server, when performing
 * processing operations.
 *
 * <p>We store data using SerializedClassifierInstance so that: - We do not need to know the
 * languages - We can inspect the nodes while we could not if we stored the data serialized in JSON
 * or binary formats.
 *
 * <p>Different clients can then still work with nodes or JSON or binary formats.
 *
 * <p>Also look at {@link NodesLevelInMemoryServerClient} for easier handling of node storage and
 * retrieval.
 */
public class InMemoryServer {

  /** Internally we store the data separately for each repository. */
  private final Map<String, RepositoryData> repositories = new ConcurrentHashMap<>();

  private final boolean materializeClassifierIndex;

  /** Generates the participation ids, unique across all the repositories of this server. */
  private final AtomicLong participationIdGenerator = new AtomicLong();

  /** The participations of each repository. */
  private final Map<String, ParticipationManager> participationManagers = new ConcurrentHashMap<>();

  /** The server side of each monitored delta channel: each channel is a connection. */
  private final Map<DeltaChannel, DeltaSession> deltaSessions = new ConcurrentHashMap<>();

  public InMemoryServer() {
    this(true);
  }

  public InMemoryServer(boolean materializeClassifierIndex) {
    this.materializeClassifierIndex = materializeClassifierIndex;
  }

  public @NotNull RepositoryConfiguration getRepositoryConfiguration(
      @NotNull String repositoryName) {
    return getRepository(repositoryName).configuration;
  }

  /**
   * The current version of the repository: the version returned by the last command which changed
   * it ({@code v-0} before any change).
   */
  public @NotNull RepositoryVersionToken getCurrentVersion(@NotNull String repositoryName) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    RepositoryData repositoryData = getRepository(repositoryName);
    repositoryData.lock.readLock().lock();
    try {
      return repositoryData.currentVersion();
    } finally {
      repositoryData.lock.readLock().unlock();
    }
  }

  public @NotNull List<String> ids(@NotNull String repositoryName, int count) {
    if (count < 0) {
      throw new IllegalArgumentException("One can ask for zero or more ids");
    }
    RepositoryData repositoryData = getRepository(repositoryName);
    return repositoryData.ids(count);
  }

  public @NotNull Set<RepositoryConfiguration> listRepositories() {
    return repositories.values().stream().map(r -> r.configuration).collect(Collectors.toSet());
  }

  public void createRepository(@NotNull RepositoryConfiguration repositoryConfiguration) {
    Objects.requireNonNull(repositoryConfiguration, "repositoryConfiguration should not be null");
    if (repositoryConfiguration.getHistorySupport() == HistorySupport.ENABLED) {
      throw new IllegalArgumentException(
          "The InMemoryServer does not support History for the time being");
    }
    repositories.put(
        repositoryConfiguration.getName(),
        new RepositoryData(repositoryConfiguration, materializeClassifierIndex));
  }

  public void deleteRepository(@NotNull String repositoryName) {
    Objects.requireNonNull(repositoryName, "repositoryName should not be null");
    if (!repositories.containsKey(repositoryName)) {
      throw new IllegalArgumentException();
    }
    repositories.remove(repositoryName);
    participationManagers.remove(repositoryName);
    deltaSessions.values().removeIf(session -> session.repositoryName.equals(repositoryName));
  }

  /**
   * The ids of the partitions of the repository, in the order in which they were created.
   *
   * @return a list which cannot be modified, and which is not affected by later changes to the
   *     repository
   */
  public @NotNull List<String> listPartitionIDs(@NotNull String repositoryName) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    RepositoryData repositoryData = getRepository(repositoryName);
    // The cached list is immutable and it is published through a volatile field: when the
    // partitions did not change since it was built there is no need to take the lock
    List<String> cached = repositoryData.partitionIDs.cachedSnapshot();
    if (cached != null) {
      return cached;
    }
    repositoryData.lock.readLock().lock();
    try {
      return repositoryData.partitionIDs.unmodifiableSnapshot();
    } finally {
      repositoryData.lock.readLock().unlock();
    }
  }

  /**
   * Creates the partitions: the nodes without parent are the new partitions, and the other nodes
   * must be their descendants. The command is transactional: if it fails the repository is not
   * changed.
   *
   * @throws BulkCommandException (an {@link IllegalArgumentException}) if a partition already
   *     exists ({@code PartitionAlreadyExists}), has a parent ({@code PartitionHasParent}), or the
   *     nodes do not form valid trees
   */
  public @NotNull RepositoryVersionToken createPartitionFromChunk(
      @NotNull String repositoryName, @NotNull List<SerializedClassifierInstance> partitions) {
    Objects.requireNonNull(partitions, "partitions should not be null");
    RepositoryData repositoryData = getRepository(repositoryName);
    repositoryData.lock.writeLock().lock();
    try {
      repositoryData.createPartitionsTransactional(partitions);
      return repositoryData.bumpVersion();
    } finally {
      repositoryData.lock.writeLock().unlock();
    }
  }

  public @NotNull RepositoryVersionToken createPartition(
      @NotNull String repositoryName,
      @NotNull Node partition,
      @NotNull AbstractSerialization serialization) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    Objects.requireNonNull(partition, "Partition should not be null");
    Objects.requireNonNull(serialization, "Serialization should not be null");
    if (partition.getParent() != null) {
      throw new IllegalArgumentException("Partition should not have a parent");
    }

    SerializationChunk serializationChunk =
        serialization.serializeNodesToSerializationChunk(partition);
    return createPartitionFromChunk(repositoryName, serializationChunk.getClassifierInstances());
  }

  /**
   * Deletes the partitions with all their contents (children and annotations, transitively).
   * Unknown ids are ignored. The command is transactional: if it fails the repository is not
   * changed.
   *
   * @throws BulkCommandException (an {@link IllegalArgumentException}) with kind {@code
   *     NodeIsNotPartition} if one of the ids is not the id of a partition
   */
  public @NotNull RepositoryVersionToken deletePartitions(
      @NotNull String repositoryName, @NotNull List<String> partitionIds) {
    Objects.requireNonNull(partitionIds, "partitionIds should not be null");
    RepositoryData repositoryData = getRepository(repositoryName);
    repositoryData.lock.writeLock().lock();
    try {
      repositoryData.deletePartitionsTransactional(partitionIds);
      return repositoryData.bumpVersion();
    } finally {
      repositoryData.lock.writeLock().unlock();
    }
  }

  /**
   * Retrieves the nodes with the given ids, with their descendants down to the depth limit.
   *
   * @throws BulkCommandException (an {@link IllegalArgumentException}) if an id is unknown ({@code
   *     IdNotFound}) or the limit is negative ({@code DepthLimitIncorrect}). Use {@link
   *     #retrieveReportingUnknown} to have unknown ids reported without failing.
   */
  public List<SerializedClassifierInstance> retrieve(
      @NotNull String repositoryName, List<String> nodeIds, int limit) {
    RetrieveResult result = retrieveReportingUnknown(repositoryName, nodeIds, limit);
    if (!result.getUnknownIds().isEmpty()) {
      String id = result.getUnknownIds().get(0);
      throw BulkCommandException.of(
          BulkMessageKind.ID_NOT_FOUND, "Node with id " + id + " cannot be found", "nodeId", id);
    }
    return result.getNodes();
  }

  /**
   * Like {@link #retrieve}, but ids which do not exist do not make the command fail: they are
   * listed in the result.
   */
  public @NotNull RetrieveResult retrieveReportingUnknown(
      @NotNull String repositoryName, @NotNull List<String> nodeIds, int limit) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    Objects.requireNonNull(nodeIds, "nodeIds should not be null");
    RepositoryData repositoryData = getRepository(repositoryName);
    repositoryData.lock.readLock().lock();
    try {
      return repositoryData.retrieveReportingUnknown(nodeIds, limit);
    } finally {
      repositoryData.lock.readLock().unlock();
    }
  }

  public @Nullable ClassifierInstance<?> retrieveAsClassifierInstance(
      @NotNull String repositoryName,
      @NotNull String nodeId,
      @NotNull AbstractSerialization serialization) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    Objects.requireNonNull(nodeId, "NodeId should not be null");
    Objects.requireNonNull(serialization, "Serialization should not be null");
    List<SerializedClassifierInstance> serializedNodes =
        retrieve(repositoryName, List.of(nodeId), 1);
    if (serializedNodes.isEmpty()) {
      return null;
    }
    LionWebVersion lionWebVersion =
        repositories.get(repositoryName).configuration.getLionWebVersion();
    List<ClassifierInstance<?>> nodes =
        serialization.deserializeSerializationChunk(
            SerializationChunk.fromNodes(lionWebVersion, serializedNodes));
    return nodes.stream().filter(n -> Objects.equals(n.getID(), nodeId)).findFirst().orElse(null);
  }

  /**
   * Creates or updates nodes. The command is transactional: if the nodes would lead to a malformed
   * tree nothing is changed and a {@link BulkCommandException} (an {@link
   * IllegalArgumentException}) is thrown. See the bulk API specification for the message kinds.
   *
   * @param nodes {@link io.lionweb.serialization.LowLevelJsonSerialization} can produce {@link
   *     SerializedClassifierInstance} nodes, if we need to store data from JSON files.
   */
  public RepositoryVersionToken store(
      @NotNull String repositoryName, @NotNull List<SerializedClassifierInstance> nodes) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    RepositoryData repositoryData = getRepository(repositoryName);
    repositoryData.lock.writeLock().lock();
    try {
      repositoryData.storeTransactional(nodes);
      return repositoryData.bumpVersion();
    } finally {
      repositoryData.lock.writeLock().unlock();
    }
  }

  //
  // Inspection
  //

  public Map<ClassifierKey, ClassifierResult> nodesByClassifier(@NotNull String repositoryName) {
    return nodesByClassifier(repositoryName, Integer.MAX_VALUE);
  }

  public ClassifierResult nodesByClassifier(@NotNull String repositoryName, ClassifierKey key) {
    return nodesByClassifier(repositoryName, Integer.MAX_VALUE, key);
  }

  public Map<ClassifierKey, ClassifierResult> nodesByClassifier(
      @NotNull String repositoryName, @Nullable Integer limit) {
    RepositoryData repositoryData = getRepository(repositoryName);
    return repositoryData.nodesByClassifier(limit);
  }

  public ClassifierResult nodesByClassifier(
      @NotNull String repositoryName, @Nullable Integer limit, ClassifierKey key) {
    RepositoryData repositoryData = getRepository(repositoryName);
    return repositoryData.nodesByClassifier(limit, key);
  }

  public Map<String, ClassifierResult> nodesByLanguage(@NotNull String repositoryName) {
    return nodesByLanguage(repositoryName, Integer.MAX_VALUE);
  }

  public Map<String, ClassifierResult> nodesByLanguage(
      @NotNull String repositoryName, @Nullable Integer limit) {
    int actualLimit = (limit != null) ? limit : Integer.MAX_VALUE;
    RepositoryData repositoryData = getRepository(repositoryName);
    Map<String, List<SerializedClassifierInstance>> byMetapointer =
        repositoryData.nodesByID.values().stream()
            .collect(Collectors.groupingBy(n -> n.getClassifier().getLanguage()));
    Map<String, ClassifierResult> res = new HashMap<>();
    for (Map.Entry<String, List<SerializedClassifierInstance>> entry : byMetapointer.entrySet()) {
      ClassifierResult cr =
          new ClassifierResult(
              entry.getValue().stream()
                  .limit(actualLimit)
                  .map(n -> n.getID())
                  .collect(Collectors.toSet()),
              entry.getValue().size());
      res.put(entry.getKey(), cr);
    }
    return res;
  }

  /**
   * Checks the consistency of all repositories stored in the system and aggregates any validation
   * issues found into a single {@link ValidationResult}.
   *
   * <p>The method iterates through all repository data, invokes their individual consistency
   * checks, and collects any issues reported into the resulting validation result object.
   *
   * <p>This is intended for debugging purposes.
   *
   * @return a {@link ValidationResult} containing all identified issues, or an empty result if no
   *     issues were found.
   */
  public @NotNull ValidationResult checkConsistency() {
    ValidationResult result = new ValidationResult();
    for (RepositoryData repositoryData : repositories.values()) {
      ValidationResult partial = repositoryData.checkConsistency();
      result.getIssues().addAll(partial.getIssues());
    }
    return result;
  }

  //
  // Delta methods
  //

  /**
   * Monitors the specified {@link DeltaChannel} to handle command and query operations for a given
   * repository.
   *
   * <p>This method sets up the provided DeltaChannel by registering command and query receivers
   * that are tailored to the context of the specified repository. The command receiver is
   * responsible for processing client-initiated commands, while the query receiver handles queries
   * requesting information from the repository.
   *
   * <p>Each channel is one connection of one client. The participation of the client is bound to
   * the channel by {@code SignOnRequest} and {@code ReconnectRequest}, and it is not taken from the
   * messages: subscriptions and commands received through the channel are attributed to it, and the
   * events addressed to it are sent through the channel (see {@link DeltaChannel#sendEvent(String,
   * io.lionweb.client.delta.messages.DeltaEvent)}). A participation can be resumed on another
   * channel with a {@code ReconnectRequest}.
   *
   * <p>The server keeps track, for each participation, of the partitions it is subscribed to
   * (through {@code SubscribeToPartitionContentsRequest}, {@code
   * UnsubscribeFromPartitionContentsRequest}, {@code ListAndSubscribePartitionsRequest}, and by
   * creating a partition), and of whether it is subscribed to changes to the list of partitions
   * (through {@code ListAndSubscribePartitionsRequest}). The participation which sent a command
   * always receives the events it causes; the other participations receive the events concerning
   * the partitions they are subscribed to, and the events concerning the creation or deletion of
   * partitions if they are subscribed to the list of partitions. Error events are sent only to the
   * participation that issued the failing command.
   *
   * <p>Each participation has its own sequence of event numbers, starting at 1 and without gaps.
   * Events are numbered and sent in the order in which the commands causing them are applied. While
   * a participation is not bound to any channel it receives no events; {@code ReconnectResponse}
   * reports the number of the last event sent to it.
   *
   * @param repositoryName the name of the repository associated with the DeltaChannel
   * @param channel the DeltaChannel to monitor; must not be null
   * @throws NullPointerException if the specified channel is null
   */
  public void monitorDeltaChannel(@NotNull String repositoryName, @NotNull DeltaChannel channel) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    Objects.requireNonNull(channel, "Channel should not be null");
    DeltaSession session = new DeltaSession(repositoryName, channel);
    DeltaSession previous = deltaSessions.put(channel, session);
    if (previous != null) {
      closeSession(previous);
    }
    channel.registerCommandReceiver(new DeltaCommandReceiverImpl(session, this));
    channel.registerQueryReceiver(new DeltaQueryReceiverImpl(session, this));
  }

  /**
   * Stops monitoring the given channel, for example because the connection it represents has been
   * closed. The participation bound to the channel, if any, stays active: it receives no events
   * until it is resumed on another channel with a {@code ReconnectRequest}.
   */
  public void unmonitorDeltaChannel(@NotNull DeltaChannel channel) {
    Objects.requireNonNull(channel, "Channel should not be null");
    DeltaSession session = deltaSessions.remove(channel);
    if (session != null) {
      closeSession(session);
    }
  }

  /**
   * The id of the participation currently bound to the given monitored channel, or null if the
   * channel is not monitored or no participation is bound to it.
   */
  public @Nullable String getParticipationId(@NotNull DeltaChannel channel) {
    ParticipationManager.Participation participation = participationOf(channel);
    return participation == null ? null : participation.id;
  }

  /**
   * The id of the client of the participation currently bound to the given monitored channel, or
   * null if the channel is not monitored or no participation is bound to it.
   */
  public @Nullable String getClientId(@NotNull DeltaChannel channel) {
    ParticipationManager.Participation participation = participationOf(channel);
    return participation == null ? null : participation.clientId;
  }

  /**
   * Sends an {@link ErrorEvent} to the participation bound to the given monitored channel, for
   * example because the channel received a message which it could not understand. The event is
   * numbered like the other events of the participation. If no participation is bound to the
   * channel, the event is sent with sequence number 0, as it does not belong to any participation.
   */
  public void sendErrorEvent(
      @NotNull DeltaChannel channel, @NotNull String errorCode, @Nullable String message) {
    Objects.requireNonNull(channel, "Channel should not be null");
    Objects.requireNonNull(errorCode, "errorCode should not be null");
    DeltaSession session = deltaSessions.get(channel);
    if (session == null) {
      throw new IllegalArgumentException("The channel is not monitored");
    }
    RepositoryData repositoryData = getRepository(session.repositoryName);
    Lock lock = repositoryData.lock.writeLock();
    lock.lock();
    try {
      ParticipationManager.Participation participation = session.participation;
      if (participation != null) {
        participationManager(session.repositoryName)
            .sendTo(participation, seqNum -> new ErrorEvent(seqNum, errorCode, message));
      } else {
        channel.sendEvent(ignoredSequenceNumber -> new ErrorEvent(0, errorCode, message));
      }
    } finally {
      lock.unlock();
    }
  }

  //
  // Package-protected methods
  //

  /** The participations of the given repository. */
  @NotNull
  ParticipationManager participationManager(@NotNull String repositoryName) {
    return participationManagers.computeIfAbsent(
        repositoryName, k -> new ParticipationManager(participationIdGenerator));
  }

  private @Nullable ParticipationManager.Participation participationOf(
      @NotNull DeltaChannel channel) {
    Objects.requireNonNull(channel, "Channel should not be null");
    DeltaSession session = deltaSessions.get(channel);
    return session == null ? null : session.participation;
  }

  private void closeSession(@NotNull DeltaSession session) {
    RepositoryData repositoryData = repositories.get(session.repositoryName);
    if (repositoryData == null) {
      return;
    }
    Lock lock = repositoryData.lock.writeLock();
    lock.lock();
    try {
      participationManager(session.repositoryName).close(session);
    } finally {
      lock.unlock();
    }
  }

  @NotNull
  RepositoryData getRepository(@NotNull String repositoryName) {
    Objects.requireNonNull(repositoryName, "RepositoryName should not be null");
    RepositoryData repositoryData = repositories.get(repositoryName);
    if (repositoryData == null) {
      throw new IllegalArgumentException("Cannot find repository named " + repositoryName);
    }
    return repositoryData;
  }
}
