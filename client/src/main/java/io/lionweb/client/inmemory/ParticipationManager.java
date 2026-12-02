package io.lionweb.client.inmemory;

import io.lionweb.client.delta.DeltaProtocolVersion;
import io.lionweb.client.delta.messages.DeltaEvent;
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

    private volatile boolean subscribedToPartitionList = false;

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

    @Override
    public String toString() {
      return "Participation{" + id + '}';
    }
  }

  /** Generates the participation ids; it can be shared by several managers. */
  private final @NotNull AtomicLong participationIdGenerator;

  /** Participations that are currently active (signed on, not yet signed off), by id. */
  private final Map<String, Participation> activeParticipations = new ConcurrentHashMap<>();

  /** For each partition, the participations subscribed to its contents. */
  private final Map<String, Set<Participation>> subscribersByPartition = new ConcurrentHashMap<>();

  /** The participations subscribed to the creation and deletion of partitions. */
  private final Set<Participation> partitionListSubscribers = ConcurrentHashMap.newKeySet();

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
    partitionListSubscribers.remove(participation);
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

  /** Records that the participation is subscribed to the creation and deletion of partitions. */
  void subscribeToPartitionList(@NotNull Participation participation) {
    if (isActive(participation)) {
      participation.subscribedToPartitionList = true;
      partitionListSubscribers.add(participation);
    }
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
    if (sender != null) {
      deliver(sender, producer);
    }
    if (partitionIds.size() == 1) {
      Set<Participation> subscribers = subscribersByPartition.get(partitionIds.iterator().next());
      if (subscribers != null) {
        for (Participation participation : subscribers) {
          if (participation != sender) {
            deliver(participation, producer);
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
            deliver(participation, producer);
          }
        }
      }
      index++;
    }
  }

  /**
   * Sends an event concerning the creation or the deletion of the given partitions: it is received
   * by the sender of the command causing it, by the participations subscribed to the list of
   * partitions and by the participations subscribed to the contents of the given partitions. Each
   * participation receives it at most once.
   *
   * @param sender the participation which sent the command causing the event, or null
   */
  void sendPartitionEvent(
      @Nullable Participation sender,
      @NotNull List<String> partitionIds,
      @NotNull IntFunction<DeltaEvent> producer) {
    if (sender != null) {
      deliver(sender, producer);
    }
    for (Participation participation : partitionListSubscribers) {
      if (participation != sender) {
        deliver(participation, producer);
      }
    }
    for (int i = 0; i < partitionIds.size(); i++) {
      Set<Participation> subscribers = subscribersByPartition.get(partitionIds.get(i));
      if (subscribers != null) {
        for (Participation participation : subscribers) {
          if (participation != sender
              && !participation.subscribedToPartitionList
              && !isSubscribedToAnyOfTheFirst(participation, partitionIds, i)) {
            deliver(participation, producer);
          }
        }
      }
    }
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
}
