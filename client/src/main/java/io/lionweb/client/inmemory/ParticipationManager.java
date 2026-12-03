package io.lionweb.client.inmemory;

import io.lionweb.client.delta.CommandSource;
import io.lionweb.client.delta.DeltaProtocolVersion;
import io.lionweb.client.delta.messages.AdditionalInfo;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.events.CompositeEvent;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntFunction;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Keeps track of the participations of one repository of the {@link InMemoryServer}, of their
 * subscriptions and of the connection ({@link DeltaSession}) each of them is bound to, and routes
 * the events to them.
 *
 * <p>Each participation has its own sequence of event numbers, starting at 1 and without gaps: a
 * number is assigned to an event only when the event is actually delivered to the connection the
 * participation is bound to. Events are routed while holding the write lock of the repository, so
 * the sequence numbers of each participation follow the order in which the commands are applied,
 * and the events are delivered in that order.
 */
class ParticipationManager {

  /** How a participation follows the creation and the deletion of partitions. */
  enum ChangingPartitionsMode {
    /** It does not follow them (other than for the partitions it is subscribed to). */
    NONE,
    /**
     * Through {@code SubscribeToChangingPartitions}: it receives the full new partitions, and it is
     * subscribed to them.
     */
    SUBSCRIBE,
    /**
     * Through {@code InformAboutChangingPartitions}: it receives the new partitions up to a depth,
     * and it is not subscribed to them.
     */
    INFORM
  }

  /**
   * A participation: the state the repository keeps for a client between its SignOn and its
   * SignOff, across reconnections.
   */
  static final class Participation {
    final @NotNull String id;
    final @NotNull String clientId;
    final @NotNull DeltaProtocolVersion deltaProtocolVersion;

    /** The partitions whose contents this participation is subscribed to. */
    private final Set<String> subscribedPartitions = ConcurrentHashMap.newKeySet();

    /**
     * How this participation follows the creation and the deletion of partitions. The fields
     * describing it are only changed while holding the write lock of the repository.
     */
    private volatile @NotNull ChangingPartitionsMode changingPartitionsMode =
        ChangingPartitionsMode.NONE;

    private volatile boolean partitionCreation = false;
    private volatile boolean partitionDeletion = false;

    /** For {@link ChangingPartitionsMode#INFORM}: the depth of the new partitions it receives. */
    private volatile int partitionCreationDepthLimit = Integer.MAX_VALUE;

    /**
     * The sequence number of the last event delivered to this participation. It is only changed
     * while holding the write lock of the repository.
     */
    private volatile int lastSentSequenceNumber = 0;

    /** The connection this participation is bound to, or null while it is disconnected. */
    private volatile @Nullable DeltaSession session;

    private Participation(
        @NotNull String id,
        @NotNull String clientId,
        @NotNull DeltaProtocolVersion deltaProtocolVersion) {
      this.id = id;
      this.clientId = clientId;
      this.deltaProtocolVersion = deltaProtocolVersion;
    }

    int getLastSentSequenceNumber() {
      return lastSentSequenceNumber;
    }

    @Nullable
    DeltaSession getSession() {
      return session;
    }

    boolean isSubscribedTo(@NotNull String partitionId) {
      return subscribedPartitions.contains(partitionId);
    }

    @NotNull
    ChangingPartitionsMode getChangingPartitionsMode() {
      return changingPartitionsMode;
    }

    boolean isFollowingPartitionCreation() {
      return partitionCreation;
    }

    boolean isFollowingPartitionDeletion() {
      return partitionDeletion;
    }

    @Override
    public String toString() {
      return "Participation{" + id + '}';
    }
  }

  /**
   * Produces the event about new partitions: with the full partitions when the depth limit is
   * {@link Integer#MAX_VALUE}, otherwise with the partitions up to the given depth.
   */
  @FunctionalInterface
  interface PartitionAddedProducer {
    @NotNull
    DeltaEvent produce(int sequenceNumber, int depthLimit);
  }

  /** Where the routed events go: delivered, or collected into a composite event. */
  private interface EventSink {
    void deliver(@NotNull Participation participation, @NotNull IntFunction<DeltaEvent> producer);
  }

  private static final EventSink DIRECT = ParticipationManager::deliver;

  /** Generates the participation ids; it can be shared by several managers. */
  private final @NotNull AtomicLong participationIdGenerator;

  /** Participations that are currently active (signed on, not yet signed off), by id. */
  private final Map<String, Participation> activeParticipations = new ConcurrentHashMap<>();

  /** For each partition, the participations subscribed to its contents. */
  private final Map<String, Set<Participation>> subscribersByPartition = new ConcurrentHashMap<>();

  /** The participations following the creation of partitions. */
  private final Set<Participation> partitionCreationFollowers = ConcurrentHashMap.newKeySet();

  /** The participations following the deletion of partitions. */
  private final Set<Participation> partitionDeletionFollowers = ConcurrentHashMap.newKeySet();

  ParticipationManager(@NotNull AtomicLong participationIdGenerator) {
    this.participationIdGenerator =
        Objects.requireNonNull(participationIdGenerator, "participationIdGenerator");
  }

  //
  // Participations
  //

  /** Starts a new participation. */
  @NotNull
  Participation createParticipation(
      @NotNull String clientId, @NotNull DeltaProtocolVersion deltaProtocolVersion) {
    Participation participation =
        new Participation(
            "participation-" + participationIdGenerator.incrementAndGet(),
            clientId,
            deltaProtocolVersion);
    activeParticipations.put(participation.id, participation);
    return participation;
  }

  /** Returns the active participation with the given id, or null. */
  @Nullable
  Participation getActiveParticipation(@Nullable String participationId) {
    return participationId == null ? null : activeParticipations.get(participationId);
  }

  boolean isActive(@Nullable Participation participation) {
    return participation != null && activeParticipations.get(participation.id) == participation;
  }

  /**
   * Ends the participation: it is unbound from its connection and its subscriptions are removed.
   */
  void drop(@NotNull Participation participation) {
    activeParticipations.remove(participation.id, participation);
    unbind(participation);
    for (String partitionId : participation.subscribedPartitions) {
      Set<Participation> subscribers = subscribersByPartition.get(partitionId);
      if (subscribers != null) {
        subscribers.remove(participation);
      }
    }
    participation.subscribedPartitions.clear();
    partitionCreationFollowers.remove(participation);
    partitionDeletionFollowers.remove(participation);
  }

  /**
   * Binds the participation to the given connection. If it was bound to another connection, that
   * connection loses it. If the connection was bound to another participation, that participation
   * is now disconnected (but still active, so that it can be resumed with a Reconnect).
   */
  void bind(@NotNull Participation participation, @NotNull DeltaSession session) {
    unbind(participation);
    Participation previous = session.participation;
    if (previous != null && previous != participation) {
      previous.session = null;
    }
    session.participation = participation;
    participation.session = session;
  }

  /** Disconnects the participation from its connection, if any. */
  void unbind(@NotNull Participation participation) {
    DeltaSession session = participation.session;
    if (session != null) {
      if (session.participation == participation) {
        session.participation = null;
      }
      participation.session = null;
    }
  }

  /** The connection is closed: the participation bound to it, if any, is now disconnected. */
  void close(@NotNull DeltaSession session) {
    Participation participation = session.participation;
    if (participation != null) {
      unbind(participation);
    }
  }

  //
  // Subscriptions
  //

  /** Records that the participation is subscribed to the contents of the given partition. */
  void subscribeToPartition(@NotNull Participation participation, @NotNull String partitionId) {
    Objects.requireNonNull(partitionId, "partitionId must not be null");
    if (!isActive(participation)) {
      return;
    }
    if (participation.subscribedPartitions.add(partitionId)) {
      subscribersByPartition
          .computeIfAbsent(partitionId, k -> ConcurrentHashMap.newKeySet())
          .add(participation);
    }
  }

  /** Removes the subscription of the participation to the contents of the given partition. */
  void unsubscribeFromPartition(@NotNull Participation participation, @NotNull String partitionId) {
    Objects.requireNonNull(partitionId, "partitionId must not be null");
    if (participation.subscribedPartitions.remove(partitionId)) {
      Set<Participation> subscribers = subscribersByPartition.get(partitionId);
      if (subscribers != null) {
        subscribers.remove(participation);
      }
    }
  }

  /** Removes all the subscriptions to the given partition, for example because it was deleted. */
  void removeAllSubscriptionsTo(@NotNull String partitionId) {
    Objects.requireNonNull(partitionId, "partitionId must not be null");
    Set<Participation> subscribers = subscribersByPartition.remove(partitionId);
    if (subscribers != null) {
      for (Participation participation : subscribers) {
        participation.subscribedPartitions.remove(partitionId);
      }
    }
  }

  /**
   * Sets how the participation follows the creation and the deletion of partitions, as requested by
   * {@code SubscribeToChangingPartitions} or {@code InformAboutChangingPartitions}. With both
   * {@code creation} and {@code deletion} false, the participation stops following them. It must be
   * called while holding the write lock of the repository.
   *
   * @param mode {@link ChangingPartitionsMode#SUBSCRIBE} or {@link ChangingPartitionsMode#INFORM}
   * @param depthLimit for {@link ChangingPartitionsMode#INFORM}, the depth of the new partitions
   *     the participation receives
   * @return false, changing nothing, if the participation follows them in the other mode: the two
   *     queries cannot be mixed
   */
  boolean followChangingPartitions(
      @NotNull Participation participation,
      @NotNull ChangingPartitionsMode mode,
      boolean creation,
      boolean deletion,
      int depthLimit) {
    if (mode == ChangingPartitionsMode.NONE) {
      throw new IllegalArgumentException("The mode must be SUBSCRIBE or INFORM");
    }
    ChangingPartitionsMode current = participation.changingPartitionsMode;
    if (current != ChangingPartitionsMode.NONE && current != mode) {
      return false;
    }
    if (!isActive(participation)) {
      return true;
    }
    participation.partitionCreation = creation;
    participation.partitionDeletion = deletion;
    participation.partitionCreationDepthLimit =
        mode == ChangingPartitionsMode.INFORM ? depthLimit : Integer.MAX_VALUE;
    participation.changingPartitionsMode =
        creation || deletion ? mode : ChangingPartitionsMode.NONE;
    if (creation) {
      partitionCreationFollowers.add(participation);
    } else {
      partitionCreationFollowers.remove(participation);
    }
    if (deletion) {
      partitionDeletionFollowers.add(participation);
    } else {
      partitionDeletionFollowers.remove(participation);
    }
    return true;
  }

  //
  // Event routing. All these methods must be called while holding the write lock of the
  // repository.
  //

  /**
   * Sends an event to a single participation, for example an error event to the participation which
   * sent the failing command.
   */
  void sendTo(@NotNull Participation participation, @NotNull IntFunction<DeltaEvent> producer) {
    deliver(participation, producer);
  }

  /**
   * Sends an event concerning the contents of the given partitions: it is received by the sender of
   * the command causing it, and by the participations subscribed to any of the partitions. Each
   * participation receives it at most once.
   *
   * @param sender the participation which sent the command causing the event, or null
   */
  void sendToSubscribers(
      @Nullable Participation sender,
      @NotNull Collection<String> partitionIds,
      @NotNull IntFunction<DeltaEvent> producer) {
    routeToSubscribers(sender, partitionIds, producer, DIRECT);
  }

  private void routeToSubscribers(
      @Nullable Participation sender,
      @NotNull Collection<String> partitionIds,
      @NotNull IntFunction<DeltaEvent> producer,
      @NotNull EventSink sink) {
    if (sender != null) {
      sink.deliver(sender, producer);
    }
    if (partitionIds.size() == 1) {
      Set<Participation> subscribers = subscribersByPartition.get(partitionIds.iterator().next());
      if (subscribers != null) {
        for (Participation participation : subscribers) {
          if (participation != sender) {
            sink.deliver(participation, producer);
          }
        }
      }
      return;
    }
    int index = 0;
    for (String partitionId : partitionIds) {
      Set<Participation> subscribers = subscribersByPartition.get(partitionId);
      if (subscribers != null) {
        for (Participation participation : subscribers) {
          if (participation != sender
              && !isSubscribedToAnyOfTheFirst(participation, partitionIds, index)) {
            sink.deliver(participation, producer);
          }
        }
      }
      index++;
    }
  }

  /**
   * Sends the event about the creation of new partitions. The sender of the command creating them
   * is subscribed to them, and receives the event. The participations following the creation of
   * partitions receive it too: the ones which used {@code SubscribeToChangingPartitions} are
   * subscribed to the new partitions, the ones which used {@code InformAboutChangingPartitions}
   * receive the partitions only up to the depth they asked for. Each participation receives the
   * event at most once.
   *
   * @param sender the participation which sent the command causing the event, or null
   */
  void sendPartitionAdded(
      @Nullable Participation sender,
      @NotNull List<String> newPartitionIds,
      @NotNull PartitionAddedProducer producer) {
    routePartitionAdded(sender, newPartitionIds, producer, DIRECT);
  }

  private void routePartitionAdded(
      @Nullable Participation sender,
      @NotNull List<String> newPartitionIds,
      @NotNull PartitionAddedProducer producer,
      @NotNull EventSink sink) {
    IntFunction<DeltaEvent> full = seqNum -> producer.produce(seqNum, Integer.MAX_VALUE);
    if (sender != null) {
      for (int i = 0; i < newPartitionIds.size(); i++) {
        subscribeToPartition(sender, newPartitionIds.get(i));
      }
      sink.deliver(sender, full);
    }
    for (Participation participation : partitionCreationFollowers) {
      if (participation == sender) {
        continue;
      }
      if (participation.changingPartitionsMode == ChangingPartitionsMode.SUBSCRIBE) {
        for (int i = 0; i < newPartitionIds.size(); i++) {
          subscribeToPartition(participation, newPartitionIds.get(i));
        }
        sink.deliver(participation, full);
      } else {
        int depthLimit = participation.partitionCreationDepthLimit;
        sink.deliver(participation, seqNum -> producer.produce(seqNum, depthLimit));
      }
    }
  }

  /**
   * Sends the event about the deletion of a partition: it is received by the sender of the command
   * causing it, by the participations following the deletion of partitions and by the
   * participations subscribed to the contents of the partition. Each participation receives it at
   * most once. The subscriptions to the partition are then removed.
   *
   * @param sender the participation which sent the command causing the event, or null
   */
  void sendPartitionDeleted(
      @Nullable Participation sender,
      @NotNull String partitionId,
      @NotNull IntFunction<DeltaEvent> producer) {
    routePartitionDeleted(sender, partitionId, producer, DIRECT);
  }

  private void routePartitionDeleted(
      @Nullable Participation sender,
      @NotNull String partitionId,
      @NotNull IntFunction<DeltaEvent> producer,
      @NotNull EventSink sink) {
    if (sender != null) {
      sink.deliver(sender, producer);
    }
    for (Participation participation : partitionDeletionFollowers) {
      if (participation != sender) {
        sink.deliver(participation, producer);
      }
    }
    Set<Participation> subscribers = subscribersByPartition.get(partitionId);
    if (subscribers != null) {
      for (Participation participation : subscribers) {
        if (participation != sender && !participation.partitionDeletion) {
          sink.deliver(participation, producer);
        }
      }
    }
    // Clients are now unsubscribed from the deleted partition: if a partition with the same ID is
    // created later, they need to subscribe again
    removeAllSubscriptionsTo(partitionId);
  }

  private static boolean isSubscribedToAnyOfTheFirst(
      @NotNull Participation participation, @NotNull Collection<String> partitionIds, int count) {
    if (count == 0) {
      return false;
    }
    int index = 0;
    for (String partitionId : partitionIds) {
      if (index++ == count) {
        return false;
      }
      if (participation.subscribedPartitions.contains(partitionId)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Delivers the event to the connection the participation is bound to, assigning it the next
   * sequence number of the participation. Nothing is sent, and no sequence number is consumed, if
   * the participation is disconnected.
   */
  private static void deliver(
      @NotNull Participation participation, @NotNull IntFunction<DeltaEvent> producer) {
    DeltaSession session = participation.session;
    if (session == null) {
      return;
    }
    int sequenceNumber = participation.lastSentSequenceNumber + 1;
    participation.lastSentSequenceNumber = sequenceNumber;
    session.deliver(participation.id, producer.apply(sequenceNumber));
  }

  //
  // Composite events
  //

  /**
   * The events caused by the parts of a composite command, collected while the parts are applied
   * and routed only once all of them have been applied. Routing is deferred, together with the
   * changes to the subscriptions it implies, so that nothing is sent, and no subscription changes,
   * if the composite command is rejected.
   */
  final class CompositeEvents {
    private final @NotNull CommandSource source;

    /** The additional infos to add to the composite event, or null. */
    private final @Nullable List<AdditionalInfo> additionalInfos;

    /** The steps to route, in order: Runnable-like routing steps or nested composite events. */
    private final List<Object> steps = new ArrayList<>();

    CompositeEvents(@NotNull CommandSource source, @Nullable List<AdditionalInfo> additionalInfos) {
      this.source = Objects.requireNonNull(source, "source must not be null");
      this.additionalInfos = additionalInfos;
    }

    /** Adds an event sent only to the given participation, e.g. a {@code NoOp}. */
    void addToSender(@NotNull Participation sender, @NotNull IntFunction<DeltaEvent> producer) {
      steps.add((RoutingStep) sink -> sink.deliver(sender, producer));
    }

    void addToSubscribers(
        @Nullable Participation sender,
        @NotNull Collection<String> partitionIds,
        @NotNull IntFunction<DeltaEvent> producer) {
      steps.add((RoutingStep) sink -> routeToSubscribers(sender, partitionIds, producer, sink));
    }

    void addPartitionAdded(
        @Nullable Participation sender,
        @NotNull List<String> newPartitionIds,
        @NotNull PartitionAddedProducer producer) {
      steps.add((RoutingStep) sink -> routePartitionAdded(sender, newPartitionIds, producer, sink));
    }

    void addPartitionDeleted(
        @Nullable Participation sender,
        @NotNull String partitionId,
        @NotNull IntFunction<DeltaEvent> producer) {
      steps.add((RoutingStep) sink -> routePartitionDeleted(sender, partitionId, producer, sink));
    }

    /** Adds the events of a nested composite command. */
    void addNested(@NotNull CompositeEvents nested) {
      steps.add(nested);
    }
  }

  private interface RoutingStep {
    void route(@NotNull EventSink sink);
  }

  /**
   * Routes the events of a composite command, and sends to each participation receiving some of
   * them a composite event with the ones it receives. The participation which sent the command
   * receives all of them. No participation receives an empty composite event. The composite event
   * has its own sequence number, preceding the ones of its parts.
   *
   * @return false if no participation received anything, because no part caused any event
   */
  boolean sendComposite(@NotNull CompositeEvents events) {
    Map<Participation, PartsBuilder> roots = new LinkedHashMap<>();
    List<CompositeEvents> path = new ArrayList<>();
    route(events, path, roots);
    for (Map.Entry<Participation, PartsBuilder> entry : roots.entrySet()) {
      Participation participation = entry.getKey();
      DeltaSession session = participation.session;
      if (session == null) {
        continue;
      }
      int[] next = {participation.lastSentSequenceNumber + 1};
      CompositeEvent event = entry.getValue().build(next);
      participation.lastSentSequenceNumber = next[0] - 1;
      session.deliver(participation.id, event);
    }
    return !roots.isEmpty();
  }

  private void route(
      @NotNull CompositeEvents events,
      @NotNull List<CompositeEvents> path,
      @NotNull Map<Participation, PartsBuilder> roots) {
    path.add(events);
    EventSink sink =
        (participation, producer) -> {
          if (participation.session != null) {
            partsFor(participation, path, roots).parts.add(producer);
          }
        };
    for (Object step : events.steps) {
      if (step instanceof CompositeEvents) {
        route((CompositeEvents) step, path, roots);
      } else {
        ((RoutingStep) step).route(sink);
      }
    }
    path.remove(path.size() - 1);
  }

  /** The parts of the composite event being built for the participation at the given path. */
  private static @NotNull PartsBuilder partsFor(
      @NotNull Participation participation,
      @NotNull List<CompositeEvents> path,
      @NotNull Map<Participation, PartsBuilder> roots) {
    PartsBuilder builder = roots.computeIfAbsent(participation, p -> new PartsBuilder(path.get(0)));
    for (int i = 1; i < path.size(); i++) {
      CompositeEvents nested = path.get(i);
      Object last = builder.parts.isEmpty() ? null : builder.parts.get(builder.parts.size() - 1);
      if (last instanceof PartsBuilder && ((PartsBuilder) last).events == nested) {
        builder = (PartsBuilder) last;
      } else {
        PartsBuilder child = new PartsBuilder(nested);
        builder.parts.add(child);
        builder = child;
      }
    }
    return builder;
  }

  /** The parts of a composite event for one participation: producers or nested builders. */
  private static final class PartsBuilder {
    final @NotNull CompositeEvents events;
    final List<Object> parts = new ArrayList<>();

    PartsBuilder(@NotNull CompositeEvents events) {
      this.events = events;
    }

    /** Builds the composite event, numbering it and its parts starting from next[0]. */
    @SuppressWarnings("unchecked")
    @NotNull
    CompositeEvent build(int[] next) {
      int sequenceNumber = next[0]++;
      List<BaseDeltaEvent<?>> events = new ArrayList<>(parts.size());
      for (Object part : parts) {
        if (part instanceof PartsBuilder) {
          events.add(((PartsBuilder) part).build(next));
        } else {
          events.add((BaseDeltaEvent<?>) ((IntFunction<DeltaEvent>) part).apply(next[0]++));
        }
      }
      CompositeEvent event =
          new CompositeEvent(sequenceNumber, events).addSource(this.events.source);
      if (this.events.additionalInfos != null) {
        event.additionalInfos.addAll(this.events.additionalInfos);
      }
      return event;
    }
  }
}
