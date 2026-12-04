package io.lionweb.client.delta;

import io.lionweb.LionWebVersion;
import io.lionweb.client.delta.messages.AdditionalInfo;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.CustomMessage;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.DeltaQuery;
import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.client.delta.messages.SplittableDeltaEvent;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.CompositeCommand;
import io.lionweb.client.delta.messages.commands.CustomCommand;
import io.lionweb.client.delta.messages.commands.annotations.*;
import io.lionweb.client.delta.messages.commands.children.*;
import io.lionweb.client.delta.messages.commands.partitions.AddPartition;
import io.lionweb.client.delta.messages.commands.partitions.DeletePartition;
import io.lionweb.client.delta.messages.commands.properties.AddProperty;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.commands.properties.DeleteProperty;
import io.lionweb.client.delta.messages.commands.references.AddReference;
import io.lionweb.client.delta.messages.commands.references.ChangeReference;
import io.lionweb.client.delta.messages.commands.references.DeleteReference;
import io.lionweb.client.delta.messages.events.ClassifierChanged;
import io.lionweb.client.delta.messages.events.CompositeEvent;
import io.lionweb.client.delta.messages.events.ContinuedEvent;
import io.lionweb.client.delta.messages.events.CustomEvent;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.NoOp;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.annotations.AnnotationAdded;
import io.lionweb.client.delta.messages.events.annotations.AnnotationDeleted;
import io.lionweb.client.delta.messages.events.annotations.AnnotationMovedAndReplacedFromOtherParent;
import io.lionweb.client.delta.messages.events.annotations.AnnotationMovedAndReplacedInSameParent;
import io.lionweb.client.delta.messages.events.annotations.AnnotationMovedFromOtherParent;
import io.lionweb.client.delta.messages.events.annotations.AnnotationMovedInSameParent;
import io.lionweb.client.delta.messages.events.annotations.AnnotationReplaced;
import io.lionweb.client.delta.messages.events.children.*;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.events.partitions.PartitionDeleted;
import io.lionweb.client.delta.messages.events.properties.PropertyAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.events.properties.PropertyDeleted;
import io.lionweb.client.delta.messages.events.references.ReferenceAdded;
import io.lionweb.client.delta.messages.events.references.ReferenceChanged;
import io.lionweb.client.delta.messages.events.references.ReferenceDeleted;
import io.lionweb.client.delta.messages.queries.*;
import io.lionweb.client.delta.messages.queries.participations.*;
import io.lionweb.client.delta.messages.queries.subscriptions.*;
import io.lionweb.language.Classifier;
import io.lionweb.language.Containment;
import io.lionweb.language.DataType;
import io.lionweb.language.Language;
import io.lionweb.language.Property;
import io.lionweb.language.Reference;
import io.lionweb.model.*;
import io.lionweb.model.impl.DynamicAnnotationInstance;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.model.impl.ProxyNode;
import io.lionweb.serialization.AbstractSerialization;
import io.lionweb.serialization.MetaPointerUtils;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.UnavailableNodePolicy;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * This Client processes communications received through a DeltaChannel and monitor nodes. Based on
 * the events received, it will update the local nodes. Based on the changes observed on the local
 * nodes, it will send the changes through the DeltaChannel.
 *
 * <p>Events whose origin commands were all produced by observing local changes are ignored, as
 * those changes are already applied; all other events, including those of commands sent through the
 * {@code send...Command} methods, are applied. {@link ErrorEvent}s are always delivered to {@link
 * #onErrorEvent(ErrorEvent)}.
 *
 * <p>Events are applied in order of sequence number; see {@link #setMaxBufferedEvents(int)}.
 *
 * <p>This class is not thread-safe: events must be delivered by one thread at a time.
 */
public class DeltaClient implements DeltaEventReceiver, DeltaQueryResponseReceiver {
  private final @NotNull DeltaChannel channel;
  private final @NotNull MonitoringObserver observer = new MonitoringObserver();
  private final @NotNull HashMap<String, Set<WeakReference<ClassifierInstance<?>>>> nodes =
      new HashMap<>();
  private final @NotNull AbstractSerialization serialization;
  private final @NotNull Set<String> queriesSent = new HashSet<>();

  /** The version of the delta protocol this client speaks, sent on SignOn and Reconnect. */
  private static final @NotNull DeltaProtocolVersion DELTA_PROTOCOL_VERSION =
      DeltaProtocolVersion.v2026_1;

  private final @NotNull String clientId;
  private final @NotNull String repositoryId;
  private final @NotNull LionWebVersion lionWebVersion;
  private @Nullable String participationId;
  private @Nullable String pendingReconnectParticipationId;
  private final @NotNull Set<String> monitoredPartitions = new LinkedHashSet<>();
  private @NotNull ParticipationState state = ParticipationState.NOT_CONNECTED;

  /** The default value for {@link #setMaxBufferedEvents(int)}. */
  public static final int DEFAULT_MAX_BUFFERED_EVENTS = 128;

  private static final @NotNull DeltaEventSequenceListener NO_OP_SEQUENCE_LISTENER =
      new DeltaEventSequenceListener() {};

  /** The sequence number of the last event processed, or 0 if no event has been processed. */
  private long lastSequenceNumber = 0;

  private long pendingReconnectSequenceNumber = 0;

  /**
   * Events received ahead of time, indexed by sequence number. Allocated only when an event is
   * received out of order.
   */
  private @Nullable TreeMap<Long, BaseDeltaEvent<?>> bufferedEvents = null;

  private int maxBufferedEvents = DEFAULT_MAX_BUFFERED_EVENTS;
  private @NotNull DeltaEventSequenceListener sequenceListener = NO_OP_SEQUENCE_LISTENER;

  /**
   * Ids of the commands sent by this participation describing changes already applied locally,
   * whose correlated event has not been received yet.
   */
  private final @NotNull Set<String> locallyAppliedCommands = new HashSet<>();

  /**
   * The additional infos attached to the commands sent, see {@link #withCommandAdditionalInfos}.
   */
  private @NotNull List<AdditionalInfo> commandAdditionalInfos = Collections.emptyList();

  /** The split event waiting for its continued chunks, or null. */
  private @Nullable SplitMessageAssembly<SplittableDeltaEvent<?>> pendingSplitEvent = null;

  /**
   * @param channel the channel used to communicate with the repository
   * @param clientId the identifier this client uses to identify itself
   * @param repositoryId the identifier of the repository to participate in
   */
  public DeltaClient(
      @NotNull DeltaChannel channel, @NotNull String clientId, @NotNull String repositoryId) {
    this(LionWebVersion.currentVersion, channel, clientId, repositoryId);
  }

  /**
   * @param lionWebVersion the LionWeb version used to (de)serialize nodes
   * @param channel the channel used to communicate with the repository
   * @param clientId the identifier this client uses to identify itself
   * @param repositoryId the identifier of the repository to participate in
   */
  public DeltaClient(
      @NotNull LionWebVersion lionWebVersion,
      @NotNull DeltaChannel channel,
      @NotNull String clientId,
      @NotNull String repositoryId) {
    Objects.requireNonNull(lionWebVersion, "lionWebVersion must not be null");
    Objects.requireNonNull(channel, "channel must not be null");
    Objects.requireNonNull(clientId, "clientId must not be null");
    Objects.requireNonNull(repositoryId, "repositoryId must not be null");

    this.clientId = clientId;
    this.repositoryId = repositoryId;
    this.lionWebVersion = lionWebVersion;
    this.channel = channel;
    this.channel.registerEventReceiver(this);
    this.channel.registerQueryResponseReceiver(this);
    this.serialization = SerializationProvider.getStandardJsonSerialization(lionWebVersion);
    this.serialization.setUnavailableParentPolicy(UnavailableNodePolicy.PROXY_NODES);
    this.serialization.setUnavailableReferenceTargetPolicy(UnavailableNodePolicy.PROXY_NODES);
    this.serialization.enableDynamicNodes();
  }

  /**
   * It is the responsibility of the caller to ensure that the partition is initially in sync with
   * the server.
   *
   * <p>The client subscribes to the contents of the partition, so that it receives the events
   * concerning it. If the client is not yet connected, the subscription is performed upon sign-on.
   */
  public void monitorPartition(@NotNull Node partition) {
    monitorPartition(partition, true);
  }

  /**
   * It is the responsibility of the caller to ensure that the partition is initially in sync with
   * the server.
   *
   * @param partition the partition to monitor
   * @param subscribe whether the client should subscribe to the contents of the partition (if the
   *     client is not yet connected, the subscription is performed upon sign-on). Pass false when
   *     the participation is already subscribed to the partition: the repository subscribes a
   *     participation to the partitions it creates and, after a {@code
   *     SubscribeToChangingPartitions} query, to the partitions created by others. Subscribing
   *     again is superfluous, and repositories may reject it.
   */
  public void monitorPartition(@NotNull Node partition, boolean subscribe) {
    Objects.requireNonNull(partition, "partition should not be null");
    synchronized (partition) {
      monitorTree(partition);
      partition.registerPartitionObserver(observer);
    }
    if (monitoredPartitions.add(partition.getID())
        && subscribe
        && state == ParticipationState.CONNECTED) {
      subscribeToMonitoredPartition(partition.getID());
    }
  }

  /**
   * Creates the given partition in the repository and monitors it, so that the following changes to
   * it are sent to the repository and the changes made by others are applied to it. The client does
   * not subscribe to the contents of the partition, as the repository subscribes a participation to
   * the partitions it creates.
   *
   * @param partition the root node of the partition to add
   */
  public void addPartition(@NotNull Node partition) {
    Objects.requireNonNull(partition, "partition must not be null");
    sendAddPartitionCommand(partition);
    monitorPartition(partition, false);
  }

  /**
   * Subscribes to a monitored partition. If the partition is not (yet) known to the repository the
   * subscription is rejected: this is tolerated, as the partition may be created later through
   * {@link #sendAddPartitionCommand(Node)}, which subscribes the creating participation to it.
   */
  private void subscribeToMonitoredPartition(@NotNull String partitionId) {
    channel.sendQuery(
        queryId -> {
          queriesSent.add(queryId);
          return new SubscribeToPartitionContentsRequest(queryId, partitionId);
        });
  }

  /**
   * Receives an event from the repository. Events are applied in order of sequence number: see the
   * class documentation.
   */
  @Override
  public void receiveEvent(@NotNull DeltaEvent event) {
    Objects.requireNonNull(event, "event must not be null");
    if (!(event instanceof BaseDeltaEvent)) {
      // Events without a sequence number cannot be ordered: they are processed immediately
      process(event);
      return;
    }
    BaseDeltaEvent<?> baseEvent = (BaseDeltaEvent<?>) event;
    long sequenceNumber = baseEvent.sequenceNumber;
    if (sequenceNumber == 0) {
      // Not part of any participation's sequence, e.g. an ErrorEvent answering a command sent
      // after sign-off (see SPEC_DEVIATIONS.md): processed immediately
      process(event);
      return;
    }
    // Events left buffered because processing a previous event failed are processed first
    if (bufferedEvents != null && !bufferedEvents.isEmpty()) drainBufferedEvents();
    if (sequenceNumber == lastSequenceNumber + 1) {
      processInOrder(baseEvent);
      if (bufferedEvents != null && !bufferedEvents.isEmpty()) drainBufferedEvents();
    } else if (sequenceNumber <= lastSequenceNumber) {
      sequenceListener.duplicateEventIgnored(sequenceNumber);
    } else {
      bufferOutOfOrderEvent(baseEvent);
    }
  }

  /** The sequence number of the last event processed, or 0 if no event has been processed. */
  public long getLastSequenceNumber() {
    return lastSequenceNumber;
  }

  /**
   * Sets the listener notified about anomalies in the sequence numbers of the events received.
   *
   * @param listener the listener, or null to remove the current one
   */
  public void setEventSequenceListener(@Nullable DeltaEventSequenceListener listener) {
    this.sequenceListener = listener == null ? NO_OP_SEQUENCE_LISTENER : listener;
  }

  /**
   * Sets how many events received ahead of time can be buffered, waiting for the events preceding
   * them. When this number is exceeded the missing events are considered lost (see {@link
   * DeltaEventSequenceListener#eventsMissed}) and the buffered events are applied. With 0, events
   * are never waited for. The default is {@link #DEFAULT_MAX_BUFFERED_EVENTS}.
   */
  public void setMaxBufferedEvents(int maxBufferedEvents) {
    if (maxBufferedEvents < 0) {
      throw new IllegalArgumentException("maxBufferedEvents must not be negative");
    }
    this.maxBufferedEvents = maxBufferedEvents;
    if (bufferedEvents != null && bufferedEvents.size() > maxBufferedEvents) skipMissingEvents();
  }

  /** The number of events received ahead of time and waiting for the events preceding them. */
  public int getBufferedEventsCount() {
    return bufferedEvents == null ? 0 : bufferedEvents.size();
  }

  /**
   * Stops waiting for the events preceding the buffered ones: the missing events are considered
   * lost (see {@link DeltaEventSequenceListener#eventsMissed}) and the buffered events are applied,
   * in order. Events missing between buffered events are skipped as well.
   */
  public void skipMissingEvents() {
    while (bufferedEvents != null && !bufferedEvents.isEmpty()) {
      long firstMissing = lastSequenceNumber + 1;
      long firstAvailable = bufferedEvents.firstKey();
      if (firstAvailable > firstMissing) {
        lastSequenceNumber = firstAvailable - 1;
        sequenceListener.eventsMissed(firstMissing, firstAvailable - 1);
      }
      drainBufferedEvents();
    }
  }

  private void bufferOutOfOrderEvent(@NotNull BaseDeltaEvent<?> event) {
    if (bufferedEvents == null) bufferedEvents = new TreeMap<>();
    long sequenceNumber = event.sequenceNumber;
    if (bufferedEvents.putIfAbsent(sequenceNumber, event) != null) {
      sequenceListener.duplicateEventIgnored(sequenceNumber);
      return;
    }
    sequenceListener.outOfOrderEventReceived(lastSequenceNumber + 1, sequenceNumber);
    if (bufferedEvents.size() > maxBufferedEvents) skipMissingEvents();
  }

  /** Processes the buffered events following, without gaps, the last event processed. */
  private void drainBufferedEvents() {
    TreeMap<Long, BaseDeltaEvent<?>> buffer = bufferedEvents;
    while (buffer != null && !buffer.isEmpty()) {
      long first = buffer.firstKey();
      if (first > lastSequenceNumber + 1) return;
      BaseDeltaEvent<?> event = buffer.pollFirstEntry().getValue();
      if (first <= lastSequenceNumber) {
        // Already covered, e.g., by the parts of a composite event
        sequenceListener.duplicateEventIgnored(first);
      } else {
        processInOrder(event);
      }
    }
  }

  /**
   * Processes an event having the next expected sequence number. The sequence number is advanced
   * before processing the event, so that an exception thrown while processing it does not block the
   * following events.
   */
  private void processInOrder(@NotNull BaseDeltaEvent<?> event) {
    lastSequenceNumber = highestSequenceNumber(event);
    BaseDeltaEvent<?> complete = reassemble(event);
    if (complete != null) {
      process(complete);
    }
  }

  /**
   * Handles split events and their continued chunks, in order of sequence number. A split event is
   * kept, without applying it, until its last {@link ContinuedEvent} is processed; any other event
   * processed meanwhile interrupts it, and the split event is then discarded. Problems are reported
   * to {@link DeltaEventSequenceListener#splitEventNotReassembled}.
   *
   * @return the event to apply now: the event itself, or the reassembled split event completed by
   *     it; null if there is nothing to apply (yet)
   */
  private @Nullable BaseDeltaEvent<?> reassemble(@NotNull BaseDeltaEvent<?> event) {
    SplitMessageAssembly<SplittableDeltaEvent<?>> pending = pendingSplitEvent;
    if (event instanceof ContinuedEvent) {
      ContinuedEvent continued = (ContinuedEvent) event;
      if (pending == null) {
        sequenceListener.splitEventNotReassembled(
            continued.sequenceNumber,
            StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE.code,
            "ContinuedEvent for event "
                + continued.continuedEventSequenceNumber
                + " received while no split event is pending");
        return null;
      }
      SplittableDeltaEvent<?> splitEvent = pending.getMessage();
      if (splitEvent.sequenceNumber != continued.continuedEventSequenceNumber) {
        pendingSplitEvent = null;
        sequenceListener.splitEventNotReassembled(
            continued.sequenceNumber,
            StandardErrorCode.UNKNOWN_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK.code,
            "ContinuedEvent for event "
                + continued.continuedEventSequenceNumber
                + " received while the pending split event is "
                + splitEvent.sequenceNumber
                + ": both have been discarded");
        return null;
      }
      if (!splitEvent.originCommands.equals(continued.originCommands)) {
        pendingSplitEvent = null;
        sequenceListener.splitEventNotReassembled(
            continued.sequenceNumber,
            StandardErrorCode.INVALID_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK.code,
            "The origin commands of ContinuedEvent "
                + continued.sequenceNumber
                + " differ from the ones of the split event "
                + splitEvent.sequenceNumber
                + ", which has been discarded");
        return null;
      }
      StandardErrorCode errorCode =
          pending.add(
              continued.continuedChunkSequenceNumber,
              continued.chunk,
              continued.continuedChunkCompleted);
      if (errorCode != null) {
        if (errorCode != StandardErrorCode.DUPLICATE_CONTINUED_CHUNK) {
          pendingSplitEvent = null;
        }
        sequenceListener.splitEventNotReassembled(
            continued.sequenceNumber,
            errorCode.code,
            "Invalid continued chunk number "
                + continued.continuedChunkSequenceNumber
                + " for the split event "
                + splitEvent.sequenceNumber);
        return null;
      }
      if (!pending.isCompleted()) {
        return null;
      }
      pendingSplitEvent = null;
      return pending.getCompletedMessage();
    }
    if (pending != null) {
      pendingSplitEvent = null;
      sequenceListener.splitEventNotReassembled(
          event.sequenceNumber,
          StandardErrorCode.INTERRUPTED_CONTINUED_CHUNK.code,
          "The split event "
              + pending.getMessage().sequenceNumber
              + " has been interrupted by event "
              + event.sequenceNumber
              + " before its last continued chunk: it has been discarded");
    }
    if (event instanceof SplittableDeltaEvent && ((SplittableDeltaEvent<?>) event).isSplit()) {
      pendingSplitEvent = new SplitMessageAssembly<>((SplittableDeltaEvent<?>) event);
      return null;
    }
    return event;
  }

  /**
   * The highest sequence number of the event: for a composite event, its parts follow it in the
   * sequence.
   */
  private static long highestSequenceNumber(@NotNull BaseDeltaEvent<?> event) {
    long result = event.sequenceNumber;
    if (event instanceof CompositeEvent) {
      for (BaseDeltaEvent<?> part : ((CompositeEvent) event).parts) {
        result = Math.max(result, highestSequenceNumber(part));
      }
    }
    return result;
  }

  /** Applies the event to the local nodes, without sending any command. */
  private void process(@NotNull DeltaEvent event) {
    boolean wasPaused = observer.paused;
    observer.paused = true;
    try {
      dispatch(event);
    } finally {
      observer.paused = wasPaused;
    }
  }

  private void dispatch(@NotNull DeltaEvent event) {
    if (!event.additionalInfos.isEmpty()) {
      onAdditionalInfos(event);
    }
    if (event instanceof BaseDeltaEvent && !(event instanceof CompositeEvent)) {
      BaseDeltaEvent<?> baseEvent = (BaseDeltaEvent<?>) event;
      boolean alreadyApplied = isAlreadyAppliedLocally(baseEvent);
      forgetLocallyAppliedCommands(baseEvent);
      if (event instanceof ErrorEvent) {
        onErrorEvent((ErrorEvent) event);
        return;
      }
      if (alreadyApplied) return;
    }
    if (event instanceof PropertyChanged) onPropertyChanged((PropertyChanged) event);
    else if (event instanceof PropertyAdded) onPropertyAdded((PropertyAdded) event);
    else if (event instanceof PropertyDeleted) onPropertyDeleted((PropertyDeleted) event);
    else if (event instanceof ChildAdded) onChildAdded((ChildAdded) event);
    else if (event instanceof ChildDeleted) onChildDeleted((ChildDeleted) event);
    else if (event instanceof ReferenceAdded) onReferenceAdded((ReferenceAdded) event);
    else if (event instanceof ReferenceChanged) onReferenceChanged((ReferenceChanged) event);
    else if (event instanceof ReferenceDeleted) onReferenceDeleted((ReferenceDeleted) event);
    else if (event instanceof ChildMovedInSameContainmentInSameParent)
      onChildMovedInSameContainmentInSameParent((ChildMovedInSameContainmentInSameParent) event);
    else if (event instanceof ChildMovedFromOtherContainmentInSameParent)
      onChildMovedFromOtherContainmentInSameParent(
          (ChildMovedFromOtherContainmentInSameParent) event);
    else if (event instanceof ChildMovedFromContainmentInOtherParent)
      onChildMovedFromContainmentInOtherParent((ChildMovedFromContainmentInOtherParent) event);
    else if (event instanceof ChildReplaced) onChildReplaced((ChildReplaced) event);
    else if (event instanceof ChildMovedAndReplacedInSameContainmentInSameParent)
      onChildMovedAndReplacedInSameContainmentInSameParent(
          (ChildMovedAndReplacedInSameContainmentInSameParent) event);
    else if (event instanceof ChildMovedAndReplacedFromOtherContainmentInSameParent)
      onChildMovedAndReplacedFromOtherContainmentInSameParent(
          (ChildMovedAndReplacedFromOtherContainmentInSameParent) event);
    else if (event instanceof ChildMovedAndReplacedFromContainmentInOtherParent)
      onChildMovedAndReplacedFromContainmentInOtherParent(
          (ChildMovedAndReplacedFromContainmentInOtherParent) event);
    else if (event instanceof ClassifierChanged) onClassifierChanged((ClassifierChanged) event);
    else if (event instanceof AnnotationAdded) onAnnotationAdded((AnnotationAdded) event);
    else if (event instanceof AnnotationDeleted) onAnnotationDeleted((AnnotationDeleted) event);
    else if (event instanceof AnnotationReplaced) onAnnotationReplaced((AnnotationReplaced) event);
    else if (event instanceof AnnotationMovedInSameParent)
      onAnnotationMovedInSameParent((AnnotationMovedInSameParent) event);
    else if (event instanceof AnnotationMovedFromOtherParent)
      onAnnotationMovedFromOtherParent((AnnotationMovedFromOtherParent) event);
    else if (event instanceof AnnotationMovedAndReplacedInSameParent)
      onAnnotationMovedAndReplacedInSameParent((AnnotationMovedAndReplacedInSameParent) event);
    else if (event instanceof AnnotationMovedAndReplacedFromOtherParent)
      onAnnotationMovedAndReplacedFromOtherParent(
          (AnnotationMovedAndReplacedFromOtherParent) event);
    else if (event instanceof CompositeEvent) {
      // No transactional semantics: the parts are processed in order, independently of each other
      for (BaseDeltaEvent<?> part : ((CompositeEvent) event).parts) {
        dispatch(part);
      }
    } else if (event instanceof PartitionAdded) {
      onPartitionAdded((PartitionAdded) event);
    } else if (event instanceof PartitionDeleted) {
      onPartitionDeleted((PartitionDeleted) event);
    } else if (event instanceof CustomEvent) {
      onCustomEvent((CustomEvent) event);
    } else if (event instanceof ContinuedEvent) {
      // Only reachable as part of a composite event, where continued chunks are not allowed
      ContinuedEvent continued = (ContinuedEvent) event;
      sequenceListener.splitEventNotReassembled(
          continued.sequenceNumber,
          StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE.code,
          "ContinuedEvent within a composite event: ignored");
    } else if (event instanceof NoOp) {
      /* no-op */
    } else
      throw new UnsupportedOperationException(
          "Unsupported event type: " + event.getClass().getName());
  }

  /**
   * Whether all the commands the event originates from have been sent by this participation to
   * communicate changes already applied locally.
   */
  private boolean isAlreadyAppliedLocally(@NotNull BaseDeltaEvent<?> event) {
    List<CommandSource> origins = event.originCommands;
    if (origins.isEmpty() || locallyAppliedCommands.isEmpty() || participationId == null) {
      return false;
    }
    for (CommandSource origin : origins) {
      if (!participationId.equals(origin.participationId)
          || !locallyAppliedCommands.contains(origin.commandId)) {
        return false;
      }
    }
    return true;
  }

  /** Once the event correlated to a locally applied command arrives, we stop tracking it. */
  private void forgetLocallyAppliedCommands(@NotNull BaseDeltaEvent<?> event) {
    if (locallyAppliedCommands.isEmpty() || participationId == null) return;
    for (CommandSource origin : event.originCommands) {
      if (participationId.equals(origin.participationId)) {
        locallyAppliedCommands.remove(origin.commandId);
      }
    }
  }

  /** Sends a command describing a change already applied to the local nodes. */
  private void sendLocallyAppliedCommand(@NotNull Function<String, DeltaCommand> commandProducer) {
    sendCommand(
        commandId -> {
          locallyAppliedCommands.add(commandId);
          return commandProducer.apply(commandId);
        });
  }

  /**
   * Sends a command through the channel, on behalf of the participation, adding the additional
   * infos set by {@link #withCommandAdditionalInfos}, if any.
   */
  private void sendCommand(@NotNull Function<String, DeltaCommand> commandProducer) {
    String participation = ensureParticipation();
    List<AdditionalInfo> infos = commandAdditionalInfos;
    if (infos.isEmpty()) {
      channel.sendCommand(participation, commandProducer);
    } else {
      channel.sendCommand(
          participation,
          commandId -> {
            DeltaCommand command = commandProducer.apply(commandId);
            command.additionalInfos.addAll(infos);
            return command;
          });
    }
  }

  /**
   * Runs the given action, attaching the given additional infos to every command sent meanwhile by
   * this client: both the commands sent through the {@code send...Command} methods and the ones
   * describing the changes made to the monitored nodes. For a composite command, they are attached
   * to the composite command, not to its parts. Calls can be nested: the inner infos are added to
   * the outer ones.
   *
   * <p>Additional infos with {@code distribute} true are copied by the repository to the events
   * resulting from the command, and so received by all the participations receiving them (see
   * {@link #onAdditionalInfos(DeltaEvent)}).
   *
   * @param additionalInfos the additional infos to attach
   * @param action the code sending the commands
   */
  public void withCommandAdditionalInfos(
      @NotNull List<AdditionalInfo> additionalInfos, @NotNull Runnable action) {
    Objects.requireNonNull(additionalInfos, "additionalInfos must not be null");
    Objects.requireNonNull(action, "action must not be null");
    List<AdditionalInfo> previous = commandAdditionalInfos;
    List<AdditionalInfo> combined = new ArrayList<>(previous.size() + additionalInfos.size());
    combined.addAll(previous);
    for (AdditionalInfo info : additionalInfos) {
      combined.add(Objects.requireNonNull(info, "additionalInfos must not contain null"));
    }
    commandAdditionalInfos = Collections.unmodifiableList(combined);
    try {
      action.run();
    } finally {
      commandAdditionalInfos = previous;
    }
  }

  /**
   * Invoked when an event with additional infos is received, before the event is processed. For a
   * composite event it is invoked for the composite event and for each of its parts having
   * additional infos. Additional infos are received, for example, when another participation sends
   * a command with additional infos to distribute, or as details of an {@link ErrorEvent}.
   *
   * <p>By default it does nothing.
   *
   * @param event the event, whose {@link DeltaEvent#additionalInfos} are not empty
   */
  protected void onAdditionalInfos(@NotNull DeltaEvent event) {}

  /** Restarts the tracking of the sequence numbers, e.g., for a new participation. */
  private void resetSequence(long newLastSequenceNumber) {
    this.lastSequenceNumber = newLastSequenceNumber;
    if (bufferedEvents != null) bufferedEvents.clear();
    pendingSplitEvent = null;
  }

  /**
   * Retrieves the participation ID associated with the current session.
   *
   * @return the participation ID if available, or {@code null} if no participation ID has been set
   *     or the client is not currently participating.
   */
  @Override
  public @Nullable String getParticipationId() {
    return participationId;
  }

  /** The identifier this client uses to identify itself on SignOn and Reconnect. */
  public @NotNull String getClientId() {
    return clientId;
  }

  /** The identifier of the repository this client participates in. */
  public @NotNull String getRepositoryId() {
    return repositoryId;
  }

  /** The version of the delta protocol this client sends on SignOn and Reconnect. */
  public @NotNull DeltaProtocolVersion getDeltaProtocolVersion() {
    return DELTA_PROTOCOL_VERSION;
  }

  public @NotNull ParticipationState getState() {
    return state;
  }

  @Override
  public void receiveQueryResponse(@NotNull DeltaQueryResponse queryResponse) {
    Objects.requireNonNull(queryResponse, "queryResponse must not be null");
    if (!queriesSent.contains(queryResponse.queryId)) return;
    if (queryResponse instanceof SignOnResponse) {
      SignOnResponse signOnResponse = (SignOnResponse) queryResponse;
      this.participationId = signOnResponse.participationId;
      this.state = ParticipationState.CONNECTED;
      // A new participation starts a new sequence of events
      resetSequence(0);
      locallyAppliedCommands.clear();
    } else if (queryResponse instanceof SignOffResponse) {
      this.state = ParticipationState.SIGNED_OFF;
    } else if (queryResponse instanceof ReconnectResponse) {
      this.participationId = pendingReconnectParticipationId;
      this.pendingReconnectParticipationId = null;
      this.state = ParticipationState.CONNECTED;
      // The repository resumes sending the events following the last one received
      resetSequence(pendingReconnectSequenceNumber);
    }
    // Callers receive the other responses via the return value of the send methods
  }

  public void sendSignOnRequest() {
    channel.sendQuery(
        queryId -> {
          queriesSent.add(queryId);
          return new SignOnRequest(queryId, DELTA_PROTOCOL_VERSION, clientId, repositoryId);
        });
    if (state == ParticipationState.CONNECTED) {
      monitoredPartitions.forEach(this::subscribeToMonitoredPartition);
    }
  }

  /** Sends a SignOffRequest to terminate the current participation. */
  public void sendSignOffRequest() {
    channel.sendQuery(
        queryId -> {
          queriesSent.add(queryId);
          return new SignOffRequest(queryId);
        });
  }

  /**
   * Resumes a prior participation after a transport-level disconnect, asking for the events
   * following the last one processed by this client (see {@link #getLastSequenceNumber()}).
   *
   * @param existingParticipationId the participationId from the previous session
   */
  public void sendReconnectRequest(@NotNull String existingParticipationId) {
    sendReconnectRequest(existingParticipationId, lastSequenceNumber);
  }

  /**
   * Resumes a prior participation after a transport-level disconnect.
   *
   * @param existingParticipationId the participationId from the previous session
   * @param lastReceivedSequenceNumber the sequence number of the last event the client received:
   *     once reconnected, the client expects the event following it
   */
  public void sendReconnectRequest(
      @NotNull String existingParticipationId, long lastReceivedSequenceNumber) {
    Objects.requireNonNull(existingParticipationId, "existingParticipationId must not be null");
    this.pendingReconnectParticipationId = existingParticipationId;
    this.pendingReconnectSequenceNumber = lastReceivedSequenceNumber;
    DeltaQueryResponse response =
        channel.sendQuery(
            queryId -> {
              queriesSent.add(queryId);
              // Version, clientId and repositoryId must match the original SignOn
              return new ReconnectRequest(
                  queryId,
                  DELTA_PROTOCOL_VERSION,
                  clientId,
                  repositoryId,
                  existingParticipationId,
                  lastReceivedSequenceNumber);
            });
    if (response instanceof ErrorResponse) {
      this.pendingReconnectParticipationId = null;
      ErrorResponse error = (ErrorResponse) response;
      throw new ErrorEventReceivedException(error.errorCode, error.message);
    }
  }

  /**
   * Sends a query and returns its response, which must be of the expected type.
   *
   * @throws ErrorEventReceivedException if the repository answered with an {@link ErrorResponse}
   */
  private <R extends DeltaQueryResponse> @NotNull R sendQueryExpecting(
      @NotNull Class<R> expectedResponseClass, @NotNull Function<String, DeltaQuery> producer) {
    DeltaQueryResponse response =
        channel.sendQuery(
            queryId -> {
              queriesSent.add(queryId);
              return producer.apply(queryId);
            });
    if (response instanceof ErrorResponse) {
      ErrorResponse error = (ErrorResponse) response;
      throw new ErrorEventReceivedException(error.errorCode, error.message);
    }
    return expectedResponseClass.cast(response);
  }

  /**
   * Requests the list of partitions currently held in the repository (the partition nodes only).
   */
  public @NotNull ListPartitionsResponse sendListPartitionsRequest() {
    return sendQueryExpecting(ListPartitionsResponse.class, ListPartitionsRequest::new);
  }

  /**
   * Requests the list of partitions currently held in the repository, each with its contents down
   * to the given depth.
   *
   * @param depthLimit 0 for the partition nodes only, 1 to include also their children and
   *     annotations, and so on
   */
  public @NotNull ListPartitionsResponse sendListPartitionsRequest(int depthLimit) {
    if (depthLimit < 0) {
      throw new IllegalArgumentException("depthLimit must not be negative");
    }
    return sendQueryExpecting(
        ListPartitionsResponse.class, queryId -> new ListPartitionsRequest(queryId, depthLimit));
  }

  /**
   * Asks the repository for ids which are not used, to be used for the nodes created by this
   * client. The repository may return fewer ids than requested.
   *
   * @param count the number of ids requested
   */
  public @NotNull GetAvailableIdsResponse sendGetAvailableIdsRequest(int count) {
    if (count < 0) {
      throw new IllegalArgumentException("count must not be negative");
    }
    return sendQueryExpecting(
        GetAvailableIdsResponse.class, queryId -> new GetAvailableIdsRequest(queryId, count));
  }

  /**
   * Asks to receive {@link PartitionAdded} events for the partitions created from now on (if {@code
   * creation} is true), subscribing to them, and {@link PartitionDeleted} events for the partitions
   * deleted from now on (if {@code deletion} is true). Each request replaces the previous one: with
   * both false the events are not received any more. It cannot be mixed with {@link
   * #sendInformAboutChangingPartitionsRequest}.
   */
  public @NotNull SubscribeToChangingPartitionsResponse sendSubscribeToChangingPartitionsRequest(
      boolean creation, boolean deletion) {
    return sendQueryExpecting(
        SubscribeToChangingPartitionsResponse.class,
        queryId -> new SubscribeToChangingPartitionsRequest(queryId, creation, deletion));
  }

  /**
   * Asks to receive {@link PartitionAdded} events, with the new partitions down to the given depth,
   * for the partitions created from now on (if {@code creation} is true), without subscribing to
   * them, and {@link PartitionDeleted} events for the partitions deleted from now on (if {@code
   * deletion} is true). Each request replaces the previous one: with both false the events are not
   * received any more. It cannot be mixed with {@link #sendSubscribeToChangingPartitionsRequest}.
   *
   * @param depthLimit the depth of the new partitions in the events: 0 for the partition nodes only
   */
  public @NotNull InformAboutChangingPartitionsResponse sendInformAboutChangingPartitionsRequest(
      boolean creation, boolean deletion, int depthLimit) {
    if (depthLimit < 0) {
      throw new IllegalArgumentException("depthLimit must not be negative");
    }
    return sendQueryExpecting(
        InformAboutChangingPartitionsResponse.class,
        queryId ->
            new InformAboutChangingPartitionsRequest(queryId, creation, deletion, depthLimit));
  }

  /**
   * Sends a custom query and returns its response.
   *
   * @param messageKind the kind of the query: it must start with {@code Custom_}
   * @param content the members of the query specific to its kind
   * @throws ErrorEventReceivedException if the repository answered with an {@link ErrorResponse},
   *     e.g. with error code {@code messageKindUnknown} because it does not understand the query
   */
  public @NotNull DeltaQueryResponse sendCustomQuery(
      @NotNull String messageKind, @NotNull com.google.gson.JsonObject content) {
    CustomMessage.requireCustomMessageKind(messageKind);
    Objects.requireNonNull(content, "content must not be null");
    return sendQueryExpecting(
        DeltaQueryResponse.class, queryId -> new CustomQuery(queryId, messageKind, content));
  }

  /**
   * Sends a custom command. A repository which does not understand it answers with an error event
   * with error code {@code messageKindUnknown} (see {@link #onErrorEvent}).
   *
   * @param messageKind the kind of the command: it must start with {@code Custom_}
   * @param content the members of the command specific to its kind
   */
  public void sendCustomCommand(
      @NotNull String messageKind, @NotNull com.google.gson.JsonObject content) {
    CustomMessage.requireCustomMessageKind(messageKind);
    Objects.requireNonNull(content, "content must not be null");
    sendCommand(commandId -> new CustomCommand(commandId, messageKind, content));
  }

  /**
   * Sends a composite command, grouping the given commands. Each part is produced from its own
   * command id, derived from the one of the composite command (e.g. {@code cmd-7-1}, {@code
   * cmd-7-2}). A part can be a composite command itself.
   *
   * <p>The in-memory repository applies the parts atomically: either all of them are applied, and a
   * {@link CompositeEvent} is received, or none is, and an error event is received.
   *
   * @param parts the producers of the parts, from their command ids
   */
  public void sendCompositeCommand(@NotNull List<Function<String, DeltaCommand>> parts) {
    Objects.requireNonNull(parts, "parts must not be null");
    List<Function<String, DeltaCommand>> producers = new ArrayList<>(parts);
    sendCommand(
        commandId -> {
          List<DeltaCommand> commands = new ArrayList<>(producers.size());
          for (int i = 0; i < producers.size(); i++) {
            commands.add(
                Objects.requireNonNull(
                    producers.get(i).apply(commandId + "-" + (i + 1)),
                    "a part of a composite command must not be null"));
          }
          return new CompositeCommand(commandId, commands);
        });
  }

  /**
   * Requests the list of partitions and registers the participation for future partition-lifecycle
   * events.
   */
  public @NotNull ListAndSubscribePartitionsResponse sendListAndSubscribePartitionsRequest() {
    return sendQueryExpecting(
        ListAndSubscribePartitionsResponse.class, ListAndSubscribePartitionsRequest::new);
  }

  /**
   * Subscribes to a specific partition, returning its current contents.
   *
   * @param partitionId node id of the partition to subscribe to
   */
  public @NotNull SubscribeToPartitionContentsResponse sendSubscribeToPartitionContentsRequest(
      @NotNull String partitionId) {
    Objects.requireNonNull(partitionId, "partitionId must not be null");
    return sendQueryExpecting(
        SubscribeToPartitionContentsResponse.class,
        queryId -> new SubscribeToPartitionContentsRequest(queryId, partitionId));
  }

  /**
   * Unsubscribes from a previously subscribed partition.
   *
   * @param partitionId node id of the partition to unsubscribe from
   */
  public @NotNull UnsubscribeFromPartitionContentsResponse
      sendUnsubscribeFromPartitionContentsRequest(@NotNull String partitionId) {
    Objects.requireNonNull(partitionId, "partitionId must not be null");
    return sendQueryExpecting(
        UnsubscribeFromPartitionContentsResponse.class,
        queryId -> new UnsubscribeFromPartitionContentsRequest(queryId, partitionId));
  }

  /**
   * Sends a command to create a new partition in the repository.
   *
   * @param partition the root node of the partition to add
   */
  public void sendAddPartitionCommand(@NotNull Node partition) {
    Objects.requireNonNull(partition, "partition must not be null");
    SerializationChunk chunk = serialization.serializeTreeToSerializationChunk(partition);
    sendCommand(commandId -> new AddPartition(commandId, chunk));
  }

  /**
   * Sends a command to delete an existing partition from the repository.
   *
   * @param partitionId node id of the partition to delete
   */
  public void sendDeletePartitionCommand(@NotNull String partitionId) {
    Objects.requireNonNull(partitionId, "partitionId must not be null");
    sendCommand(commandId -> new DeletePartition(commandId, partitionId));
  }

  /**
   * Sends a command to change the classifier of a node.
   *
   * @param nodeId id of the node whose classifier should be replaced
   * @param newClassifier the new classifier MetaPointer
   */
  public void sendChangeClassifierCommand(
      @NotNull String nodeId, @NotNull MetaPointer newClassifier) {
    Objects.requireNonNull(nodeId, "nodeId must not be null");
    Objects.requireNonNull(newClassifier, "newClassifier must not be null");
    sendCommand(commandId -> new ChangeClassifier(commandId, nodeId, newClassifier));
  }

  /**
   * Moves a child within its current containment from {@code oldIndex} to {@code newIndex}.
   *
   * @param parent id of the parent node
   * @param containment MetaPointer of the containment feature
   * @param movedChild id of the child to move
   * @param oldIndex current 0-based position of the child
   * @param newIndex desired final 0-based position after the move
   */
  public void sendMoveChildInSameContainmentInSameParentCommand(
      @NotNull String parent,
      @NotNull MetaPointer containment,
      @NotNull String movedChild,
      int oldIndex,
      int newIndex) {
    Objects.requireNonNull(parent, "parent must not be null");
    Objects.requireNonNull(containment, "containment must not be null");
    Objects.requireNonNull(movedChild, "movedChild must not be null");
    sendCommand(
        commandId ->
            new MoveChildInSameContainmentInSameParent(
                commandId, newIndex - oldIndex, movedChild, parent, containment, oldIndex));
  }

  /**
   * Moves a child from one parent/containment to a different parent/containment.
   *
   * @param oldParent id of the old parent node
   * @param oldContainment MetaPointer of the old containment feature
   * @param oldIndex current position in the old containment
   * @param newParent id of the new parent node
   * @param newContainment MetaPointer of the new containment feature
   * @param newIndex desired final position in the new containment
   * @param movedChild id of the child to move
   */
  public void sendMoveChildFromContainmentInOtherParentCommand(
      @NotNull String oldParent,
      @NotNull MetaPointer oldContainment,
      int oldIndex,
      @NotNull String newParent,
      @NotNull MetaPointer newContainment,
      int newIndex,
      @NotNull String movedChild) {
    Objects.requireNonNull(oldParent, "oldParent must not be null");
    Objects.requireNonNull(oldContainment, "oldContainment must not be null");
    Objects.requireNonNull(newParent, "newParent must not be null");
    Objects.requireNonNull(newContainment, "newContainment must not be null");
    Objects.requireNonNull(movedChild, "movedChild must not be null");
    sendCommand(
        commandId ->
            new MoveChildFromContainmentInOtherParent(
                commandId,
                newParent,
                newContainment,
                newIndex,
                oldParent,
                oldContainment,
                oldIndex,
                movedChild));
  }

  /**
   * Moves a child between two containments of the same parent.
   *
   * @param parent id of the parent node
   * @param oldContainment MetaPointer of the source containment feature
   * @param oldIndex current position in the old containment
   * @param newContainment MetaPointer of the target containment feature
   * @param newIndex desired final position in the new containment
   * @param movedChild id of the child to move
   */
  public void sendMoveChildFromOtherContainmentInSameParentCommand(
      @NotNull String parent,
      @NotNull MetaPointer oldContainment,
      int oldIndex,
      @NotNull MetaPointer newContainment,
      int newIndex,
      @NotNull String movedChild) {
    Objects.requireNonNull(parent, "parent must not be null");
    Objects.requireNonNull(oldContainment, "oldContainment must not be null");
    Objects.requireNonNull(newContainment, "newContainment must not be null");
    Objects.requireNonNull(movedChild, "movedChild must not be null");
    sendCommand(
        commandId ->
            new MoveChildFromOtherContainmentInSameParent(
                commandId, newContainment, newIndex, movedChild, parent, oldContainment, oldIndex));
  }

  /**
   * Replaces an existing child node with a new one at the same index.
   *
   * @param parent id of the parent node
   * @param containment MetaPointer of the containment feature
   * @param index position of the child to replace
   * @param replacedChild id of the child node being removed
   * @param newChild the new child node tree to insert
   */
  public void sendReplaceChildCommand(
      @NotNull String parent,
      @NotNull MetaPointer containment,
      int index,
      @NotNull String replacedChild,
      @NotNull Node newChild) {
    Objects.requireNonNull(parent, "parent must not be null");
    Objects.requireNonNull(containment, "containment must not be null");
    Objects.requireNonNull(replacedChild, "replacedChild must not be null");
    Objects.requireNonNull(newChild, "newChild must not be null");
    SerializationChunk chunk = serialization.serializeTreeToSerializationChunk(newChild);
    sendCommand(
        commandId -> new ReplaceChild(commandId, chunk, parent, containment, index, replacedChild));
  }

  /**
   * Sends a command to add a new child node to a parent in the given containment at the given
   * index.
   *
   * @param parentId id of the parent node
   * @param containment MetaPointer of the containment feature
   * @param child the new child node to add
   * @param index 0-based position at which to insert the child
   */
  public void sendAddChildCommand(
      @NotNull String parentId, @NotNull MetaPointer containment, @NotNull Node child, int index) {
    Objects.requireNonNull(parentId, "parentId must not be null");
    Objects.requireNonNull(containment, "containment must not be null");
    Objects.requireNonNull(child, "child must not be null");
    SerializationChunk chunk = serialization.serializeTreeToSerializationChunk(child);
    // The server validates that any node with parentNodeID=null is a registered partition.
    // For AddChild, the root of the subtree being added must have its parentNodeID set to the
    // parent so the server can place it correctly in the tree.
    SerializedClassifierInstance rootInst = chunk.getClassifierInstancesByID().get(child.getID());
    if (rootInst != null && rootInst.getParentNodeID() == null) {
      rootInst.setParentNodeID(parentId);
    }
    sendCommand(commandId -> new AddChild(commandId, parentId, chunk, containment, index));
  }

  /**
   * Sends a command to delete a child node from a parent's containment.
   *
   * @param parentId id of the parent node
   * @param containment MetaPointer of the containment feature
   * @param index 0-based position of the child to delete
   * @param childId id of the child node to delete
   */
  public void sendDeleteChildCommand(
      @NotNull String parentId,
      @NotNull MetaPointer containment,
      int index,
      @NotNull String childId) {
    Objects.requireNonNull(parentId, "parentId must not be null");
    Objects.requireNonNull(containment, "containment must not be null");
    Objects.requireNonNull(childId, "childId must not be null");
    sendCommand(commandId -> new DeleteChild(commandId, parentId, containment, index, childId));
  }

  /**
   * Sends a command to set a property value on a node. Uses DeleteProperty if the new value is
   * null, AddProperty if the property is not yet set, ChangeProperty otherwise.
   *
   * @param nodeId id of the node
   * @param property MetaPointer of the property feature
   * @param newValue the new value (as serialized string), or null to unset
   * @param propertyAlreadySet true if the property already has a value (sends ChangeProperty),
   *     false if it is unset (sends AddProperty). Ignored when {@code newValue} is null
   */
  public void sendSetPropertyCommand(
      @NotNull String nodeId,
      @NotNull MetaPointer property,
      @Nullable String newValue,
      boolean propertyAlreadySet) {
    Objects.requireNonNull(nodeId, "nodeId must not be null");
    Objects.requireNonNull(property, "property must not be null");
    if (newValue == null) {
      // The protocol represents unsetting a property as its deletion: values are never null
      sendCommand(commandId -> new DeleteProperty(commandId, nodeId, property));
    } else if (propertyAlreadySet) {
      sendCommand(commandId -> new ChangeProperty(commandId, nodeId, property, newValue));
    } else {
      sendCommand(commandId -> new AddProperty(commandId, nodeId, property, newValue));
    }
  }

  /**
   * Registers a language in this client's serialization context so that nodes and annotations of
   * that language can be properly deserialized from incoming events.
   *
   * @param language the language to register
   */
  public void registerLanguage(@NotNull Language language) {
    Objects.requireNonNull(language, "language must not be null");
    this.serialization.registerLanguage(language);
  }

  /**
   * Sends a command to add an annotation to a node at a given index.
   *
   * @param parentId node id of the node to annotate
   * @param annotation the annotation instance to add
   * @param index 0-based position in the parent's annotation list
   */
  public void sendAddAnnotationCommand(
      @NotNull String parentId, @NotNull AnnotationInstance annotation, int index) {
    SerializationChunk chunk = serialization.serializeTreeToSerializationChunk(annotation);
    sendCommand(commandId -> new AddAnnotation(commandId, parentId, chunk, index));
  }

  /**
   * Sends a command to delete an annotation from a node.
   *
   * @param parentId node id of the annotated node
   * @param index 0-based position of the annotation to remove
   * @param annotationId id of the annotation instance to remove
   */
  public void sendDeleteAnnotationCommand(
      @NotNull String parentId, int index, @NotNull String annotationId) {
    sendCommand(commandId -> new DeleteAnnotation(commandId, parentId, index, annotationId));
  }

  /**
   * Sends a command to replace an existing annotation of a node with a new one at the same index.
   * The replaced annotation and all its descendants are deleted.
   *
   * @param parentId node id of the annotated node
   * @param index 0-based position of the annotation to replace
   * @param replacedAnnotationId id of the annotation instance being replaced
   * @param newAnnotation the new annotation instance (and its descendants) to insert
   */
  public void sendReplaceAnnotationCommand(
      @NotNull String parentId,
      int index,
      @NotNull String replacedAnnotationId,
      @NotNull AnnotationInstance newAnnotation) {
    Objects.requireNonNull(parentId, "parentId must not be null");
    Objects.requireNonNull(replacedAnnotationId, "replacedAnnotationId must not be null");
    Objects.requireNonNull(newAnnotation, "newAnnotation must not be null");
    SerializationChunk chunk = serialization.serializeTreeToSerializationChunk(newAnnotation);
    sendCommand(
        commandId ->
            new ReplaceAnnotation(commandId, chunk, parentId, index, replacedAnnotationId));
  }

  /**
   * Sends a command to move an annotation within the same parent's annotation list.
   *
   * @param parentId node id of the annotated node
   * @param movedAnnotationId id of the annotation to move
   * @param oldIndex current 0-based position
   * @param newIndex desired final 0-based position
   */
  public void sendMoveAnnotationInSameParentCommand(
      @NotNull String parentId, @NotNull String movedAnnotationId, int oldIndex, int newIndex) {
    sendCommand(
        commandId ->
            new MoveAnnotationInSameParent(
                commandId, newIndex - oldIndex, movedAnnotationId, parentId, oldIndex));
  }

  /**
   * Sends a command to move an annotation from one node to another.
   *
   * @param oldParentId node id of the current annotated node
   * @param newParentId node id of the target annotated node
   * @param movedAnnotationId id of the annotation to move
   * @param oldIndex current 0-based position in the old parent
   * @param newIndex desired final 0-based position in the new parent
   */
  public void sendMoveAnnotationFromOtherParentCommand(
      @NotNull String oldParentId,
      @NotNull String newParentId,
      @NotNull String movedAnnotationId,
      int oldIndex,
      int newIndex) {
    sendCommand(
        commandId ->
            new MoveAnnotationFromOtherParent(
                commandId, newParentId, newIndex, movedAnnotationId, oldParentId, oldIndex));
  }

  /**
   * Moves a child from a containment of another parent to a containment of {@code newParent},
   * replacing the child at {@code newIndex}, which is deleted with all its descendants.
   *
   * @param oldParent id of the current parent of the moved child
   * @param oldContainment MetaPointer of the containment currently holding the moved child
   * @param oldIndex current position of the moved child
   * @param newParent id of the parent of the replaced child
   * @param newContainment MetaPointer of the containment holding the replaced child
   * @param newIndex position of the replaced child
   * @param replacedChild id of the child to replace
   * @param movedChild id of the child to move
   */
  public void sendMoveAndReplaceChildFromContainmentInOtherParentCommand(
      @NotNull String oldParent,
      @NotNull MetaPointer oldContainment,
      int oldIndex,
      @NotNull String newParent,
      @NotNull MetaPointer newContainment,
      int newIndex,
      @NotNull String replacedChild,
      @NotNull String movedChild) {
    Objects.requireNonNull(oldParent, "oldParent must not be null");
    Objects.requireNonNull(oldContainment, "oldContainment must not be null");
    Objects.requireNonNull(newParent, "newParent must not be null");
    Objects.requireNonNull(newContainment, "newContainment must not be null");
    Objects.requireNonNull(replacedChild, "replacedChild must not be null");
    Objects.requireNonNull(movedChild, "movedChild must not be null");
    sendCommand(
        commandId ->
            new MoveAndReplaceChildFromContainmentInOtherParent(
                commandId,
                newParent,
                newContainment,
                newIndex,
                oldParent,
                oldContainment,
                oldIndex,
                replacedChild,
                movedChild));
  }

  /**
   * Moves a child from a containment of {@code parent} to another of its containments, replacing
   * the child at {@code newIndex}, which is deleted with all its descendants.
   *
   * @param parent id of the parent node
   * @param oldContainment MetaPointer of the containment currently holding the moved child
   * @param oldIndex current position of the moved child
   * @param newContainment MetaPointer of the containment holding the replaced child
   * @param newIndex position of the replaced child
   * @param replacedChild id of the child to replace
   * @param movedChild id of the child to move
   */
  public void sendMoveAndReplaceChildFromOtherContainmentInSameParentCommand(
      @NotNull String parent,
      @NotNull MetaPointer oldContainment,
      int oldIndex,
      @NotNull MetaPointer newContainment,
      int newIndex,
      @NotNull String replacedChild,
      @NotNull String movedChild) {
    Objects.requireNonNull(parent, "parent must not be null");
    Objects.requireNonNull(oldContainment, "oldContainment must not be null");
    Objects.requireNonNull(newContainment, "newContainment must not be null");
    Objects.requireNonNull(replacedChild, "replacedChild must not be null");
    Objects.requireNonNull(movedChild, "movedChild must not be null");
    sendCommand(
        commandId ->
            new MoveAndReplaceChildFromOtherContainmentInSameParent(
                commandId,
                newContainment,
                newIndex,
                replacedChild,
                movedChild,
                parent,
                oldContainment,
                oldIndex));
  }

  /**
   * Moves a child within its containment, replacing the child at the target position, which is
   * deleted with all its descendants.
   *
   * @param parent id of the parent node
   * @param containment MetaPointer of the containment
   * @param oldIndex current position of the moved child
   * @param newIndex current position of the replaced child
   * @param replacedChild id of the child to replace
   * @param movedChild id of the child to move
   */
  public void sendMoveAndReplaceChildInSameContainmentInSameParentCommand(
      @NotNull String parent,
      @NotNull MetaPointer containment,
      int oldIndex,
      int newIndex,
      @NotNull String replacedChild,
      @NotNull String movedChild) {
    Objects.requireNonNull(parent, "parent must not be null");
    Objects.requireNonNull(containment, "containment must not be null");
    Objects.requireNonNull(replacedChild, "replacedChild must not be null");
    Objects.requireNonNull(movedChild, "movedChild must not be null");
    sendCommand(
        commandId ->
            new MoveAndReplaceChildInSameContainmentInSameParent(
                commandId,
                parent,
                containment,
                newIndex - oldIndex,
                oldIndex,
                replacedChild,
                movedChild));
  }

  /**
   * Moves an annotation from another node to {@code newParentId}, replacing the annotation at
   * {@code newIndex}, which is deleted with all its descendants.
   *
   * @param oldParentId node id of the current annotated node
   * @param oldIndex current position of the moved annotation
   * @param newParentId node id of the node holding the replaced annotation
   * @param newIndex position of the replaced annotation
   * @param replacedAnnotationId id of the annotation to replace
   * @param movedAnnotationId id of the annotation to move
   */
  public void sendMoveAndReplaceAnnotationFromOtherParentCommand(
      @NotNull String oldParentId,
      int oldIndex,
      @NotNull String newParentId,
      int newIndex,
      @NotNull String replacedAnnotationId,
      @NotNull String movedAnnotationId) {
    Objects.requireNonNull(oldParentId, "oldParentId must not be null");
    Objects.requireNonNull(newParentId, "newParentId must not be null");
    Objects.requireNonNull(replacedAnnotationId, "replacedAnnotationId must not be null");
    Objects.requireNonNull(movedAnnotationId, "movedAnnotationId must not be null");
    sendCommand(
        commandId ->
            new MoveAndReplaceAnnotationFromOtherParent(
                commandId,
                newParentId,
                newIndex,
                replacedAnnotationId,
                movedAnnotationId,
                oldParentId,
                oldIndex));
  }

  /**
   * Moves an annotation within the annotations of its node, replacing the annotation at the target
   * position, which is deleted with all its descendants.
   *
   * @param parentId node id of the annotated node
   * @param oldIndex current position of the moved annotation
   * @param newIndex current position of the replaced annotation
   * @param replacedAnnotationId id of the annotation to replace
   * @param movedAnnotationId id of the annotation to move
   */
  public void sendMoveAndReplaceAnnotationInSameParentCommand(
      @NotNull String parentId,
      int oldIndex,
      int newIndex,
      @NotNull String replacedAnnotationId,
      @NotNull String movedAnnotationId) {
    Objects.requireNonNull(parentId, "parentId must not be null");
    Objects.requireNonNull(replacedAnnotationId, "replacedAnnotationId must not be null");
    Objects.requireNonNull(movedAnnotationId, "movedAnnotationId must not be null");
    sendCommand(
        commandId ->
            new MoveAndReplaceAnnotationInSameParent(
                commandId,
                newIndex - oldIndex,
                replacedAnnotationId,
                movedAnnotationId,
                parentId,
                oldIndex));
  }

  protected void monitorNode(@NotNull Node node) {
    Objects.requireNonNull(node, "node must not be null");
    register(node);
  }

  /** Starts tracking {@code instance}, unless that very instance is already tracked. */
  private void register(@NotNull ClassifierInstance<?> instance) {
    Set<WeakReference<ClassifierInstance<?>>> refs =
        nodes.computeIfAbsent(instance.getID(), id -> new HashSet<>());
    for (WeakReference<ClassifierInstance<?>> ref : refs) {
      if (ref.get() == instance) return;
    }
    refs.add(new WeakReference<>(instance));
  }

  /**
   * Stops tracking {@code root} and all its descendants, including annotations. Only the removed
   * instances are untracked: other instances with the same id (e.g. other local copies) are kept.
   */
  private void unmonitorTree(@NotNull ClassifierInstance<?> root) {
    List<ClassifierInstance<?>> instances = new ArrayList<>();
    ClassifierInstance.collectSelfAndDescendants(root, true, instances);
    for (ClassifierInstance<?> instance : instances) {
      String id = instance.getID();
      if (id == null) continue;
      Set<WeakReference<ClassifierInstance<?>>> refs = nodes.get(id);
      if (refs == null) continue;
      refs.removeIf(
          ref -> {
            ClassifierInstance<?> registered = ref.get();
            return registered == null || registered == instance;
          });
      if (refs.isEmpty()) nodes.remove(id);
    }
  }

  /**
   * Ensures a SerializationChunk received via the delta wire format has its
   * serializationFormatVersion set before passing it to the standard serialization layer. The delta
   * protocol omits this field, so we inject the version this client was configured with.
   */
  private SerializationChunk withSerializationFormatVersion(@NotNull SerializationChunk chunk) {
    if (chunk.getSerializationFormatVersion() == null) {
      chunk.setSerializationFormatVersion(lionWebVersion.getVersionString());
    } else if (!chunk.getSerializationFormatVersion().equals(lionWebVersion.getVersionString())) {
      throw new IllegalStateException(
          "Received chunk with incompatible serialization format version: "
              + chunk.getSerializationFormatVersion()
              + ", expected: "
              + lionWebVersion.getVersionString());
    }
    return chunk;
  }

  private void onPropertyChanged(@NotNull PropertyChanged event) {
    setPropertyFromEvent(event.node, event.property, event.newValue);
  }

  /**
   * Sets, on every local copy of the node, the property value received (serialized) in an event.
   */
  private void setPropertyFromEvent(
      @NotNull String nodeId, @NotNull MetaPointer propertyMetaPointer, @Nullable String value) {
    forEachNode(
        nodeId,
        instance -> {
          Classifier<?> classifier = instance.getClassifier();
          Property property = classifier.getPropertyByMetaPointer(propertyMetaPointer);
          if (property == null) {
            throw new IllegalStateException(
                "Property not found for " + instance + " using metapointer " + propertyMetaPointer);
          }
          DataType<?> type = property.getType();
          Object deserialized =
              type == null || value == null
                  ? value
                  : serialization
                      .getPrimitiveValuesSerialization()
                      .deserialize(type, value, property.isRequired());
          instance.setPropertyValue(property, deserialized);
        });
  }

  /**
   * We are processing an event affecting a certain node. If the node is not relevant for us
   * (because we are not monitoring it), we can ignore it.
   *
   * @param nodeId the id of the node that was affected by the event
   */
  private void processRelevantNode(
      @Nullable String nodeId, Consumer<ClassifierInstance<?>> nodeOperation) {
    if (nodeId == null) return;
    forEachNode(nodeId, nodeOperation);
  }

  private @NotNull String ensureParticipation() {
    if (participationId == null) {
      throw new IllegalStateException("Participation not set");
    }
    return this.participationId;
  }

  private void onChildAdded(@NotNull ChildAdded event) {
    processRelevantNode(
        event.parent,
        instance -> {
          Node child =
              (Node)
                  serialization
                      .deserializeSerializationChunk(withSerializationFormatVersion(event.newChild))
                      .get(0);
          Containment containment = requireContainment(instance, event.containment);
          List<? extends Node> children = instance.getChildren(containment);
          if (event.index < children.size()
              && Objects.equals(children.get(event.index).getID(), child.getID())) {
            // Already present, e.g. because the change has been applied locally
            return;
          }
          monitorTree(child);
          instance.addChild(containment, child, event.index);
        });
  }

  private void onChildDeleted(@NotNull ChildDeleted event) {
    processRelevantNode(
        event.parent,
        instance -> {
          Containment containment = requireContainment(instance, event.containment);
          List<? extends Node> children = instance.getChildren(containment);
          int index = indexOfNode(children, event.index, event.deletedChild);
          if (index == -1) {
            // Already removed, e.g. because the change has been applied locally
            return;
          }
          Node deleted = children.get(index);
          instance.removeChild(containment, index);
          unmonitorTree(deleted);
        });
  }

  /**
   * The reference value received in an event. The target may be unknown (null), when only the
   * resolveInfo is available.
   */
  private static @NotNull ReferenceValue referenceValue(
      @Nullable String referred, @Nullable String resolveInfo) {
    return new ReferenceValue(referred == null ? null : new ProxyNode(referred), resolveInfo);
  }

  private void onReferenceAdded(@NotNull ReferenceAdded event) {
    processRelevantNode(
        event.parent,
        instance ->
            instance.addReferenceValue(
                requireReference(instance, event.reference),
                event.index,
                referenceValue(event.newReference, event.newResolveInfo)));
  }

  private void onPropertyAdded(@NotNull PropertyAdded event) {
    setPropertyFromEvent(event.node, event.property, event.newValue);
  }

  private void onPropertyDeleted(@NotNull PropertyDeleted event) {
    forEachNode(
        event.node,
        instance -> MetaPointerUtils.setPropertyValueByMetaPointer(instance, event.property, null));
  }

  private void onReferenceChanged(@NotNull ReferenceChanged event) {
    forEachNode(
        event.parent,
        instance -> {
          Reference reference = requireReference(instance, event.reference);
          instance.removeReferenceValue(reference, event.index);
          instance.addReferenceValue(
              reference, event.index, referenceValue(event.newReference, event.newResolveInfo));
        });
  }

  private void onReferenceDeleted(@NotNull ReferenceDeleted event) {
    forEachNode(
        event.parent,
        instance ->
            instance.removeReferenceValue(
                requireReference(instance, event.reference), event.index));
  }

  private void onChildMovedInSameContainmentInSameParent(
      @NotNull ChildMovedInSameContainmentInSameParent event) {
    Objects.requireNonNull(event, "event must not be null");
    forEachNode(
        event.parent,
        instance -> {
          Containment containment = requireContainment(instance, event.containment);
          Node child = instance.getChildren(containment).get(event.oldIndex);
          instance.removeChild(containment, event.oldIndex);
          instance.addChild(containment, child, event.oldIndex + event.indexOffset);
        });
  }

  private void onChildMovedFromOtherContainmentInSameParent(
      @NotNull ChildMovedFromOtherContainmentInSameParent event) {
    Objects.requireNonNull(event, "event must not be null");
    forEachNode(
        event.parent,
        instance -> {
          Containment oldContainment = requireContainment(instance, event.oldContainment);
          Containment newContainment = requireContainment(instance, event.newContainment);
          Node child = instance.getChildren(oldContainment).get(event.oldIndex);
          instance.removeChild(oldContainment, event.oldIndex);
          instance.addChild(newContainment, child, event.newIndex);
        });
  }

  private void onChildMovedFromContainmentInOtherParent(
      @NotNull ChildMovedFromContainmentInOtherParent event) {
    Objects.requireNonNull(event, "event must not be null");
    forEachNode(
        event.oldParent,
        oldInstance -> {
          Containment oldContainment = requireContainment(oldInstance, event.oldContainment);
          Node child = oldInstance.getChildren(oldContainment).get(event.oldIndex);
          oldInstance.removeChild(oldContainment, event.oldIndex);
          forEachNode(
              event.newParent,
              newInstance -> {
                Containment newContainment = requireContainment(newInstance, event.newContainment);
                newInstance.addChild(newContainment, child, event.newIndex);
                monitorNode(child);
              });
        });
  }

  private void onChildReplaced(@NotNull ChildReplaced event) {
    Objects.requireNonNull(event, "event must not be null");
    forEachNode(
        event.parent,
        instance -> {
          Containment containment = requireContainment(instance, event.containment);
          Node replaced = instance.getChildren(containment).get(event.index);
          instance.removeChild(containment, event.index);
          unmonitorTree(replaced);
          Node newChild =
              (Node)
                  serialization
                      .deserializeSerializationChunk(withSerializationFormatVersion(event.newChild))
                      .get(0);
          monitorTree(newChild);
          instance.addChild(containment, newChild, event.index);
        });
  }

  /**
   * Moves a child within the same containment, replacing the child initially found at {@code
   * oldIndex + indexOffset}, which is deleted. As in the specification, the moved child ends up at
   * {@code oldIndex + indexOffset - 1} when moving forward and at {@code oldIndex + indexOffset}
   * when moving backward.
   */
  private void onChildMovedAndReplacedInSameContainmentInSameParent(
      @NotNull ChildMovedAndReplacedInSameContainmentInSameParent event) {
    for (ClassifierInstance<?> instance : trackedInstances(event.parent)) {
      Containment containment = requireContainment(instance, event.containment);
      List<? extends Node> children = instance.getChildren(containment);
      int movedIndex = requireNodeIndex(children, event.oldIndex, event.movedChild, instance);
      int replacedIndex =
          requireNodeIndex(
              children, event.oldIndex + event.indexOffset, event.replacedChild, instance);
      Node moved = children.get(movedIndex);
      Node replaced = children.get(replacedIndex);
      instance.removeChild(containment, replacedIndex);
      unmonitorTree(replaced);
      instance.removeChild(containment, replacedIndex < movedIndex ? movedIndex - 1 : movedIndex);
      instance.addChild(
          containment, moved, replacedIndex > movedIndex ? replacedIndex - 1 : replacedIndex);
    }
  }

  private void onChildMovedAndReplacedFromOtherContainmentInSameParent(
      @NotNull ChildMovedAndReplacedFromOtherContainmentInSameParent event) {
    for (ClassifierInstance<?> instance : trackedInstances(event.parent)) {
      Containment oldContainment = requireContainment(instance, event.oldContainment);
      List<? extends Node> oldChildren = instance.getChildren(oldContainment);
      int movedIndex = requireNodeIndex(oldChildren, event.oldIndex, event.movedChild, instance);
      Node moved = oldChildren.get(movedIndex);
      instance.removeChild(oldContainment, movedIndex);
      replaceChild(instance, event.newContainment, event.newIndex, event.replacedChild, moved);
    }
  }

  private void onChildMovedAndReplacedFromContainmentInOtherParent(
      @NotNull ChildMovedAndReplacedFromContainmentInOtherParent event) {
    ClassifierInstance<?>[] oldParents = trackedInstances(event.oldParent);
    if (oldParents.length == 0) {
      // The moved child is not known locally: we can only delete the replaced one
      for (ClassifierInstance<?> newParent : trackedInstances(event.newParent)) {
        Containment containment = requireContainment(newParent, event.newContainment);
        List<? extends Node> children = newParent.getChildren(containment);
        int index = requireNodeIndex(children, event.newIndex, event.replacedChild, newParent);
        Node replaced = children.get(index);
        newParent.removeChild(containment, index);
        unmonitorTree(replaced);
      }
      return;
    }
    for (ClassifierInstance<?> oldParent : oldParents) {
      Containment oldContainment = requireContainment(oldParent, event.oldContainment);
      List<? extends Node> oldChildren = oldParent.getChildren(oldContainment);
      int movedIndex = requireNodeIndex(oldChildren, event.oldIndex, event.movedChild, oldParent);
      Node moved = oldChildren.get(movedIndex);
      // The moved child is detached first, as its old parent may be among the deleted nodes
      oldParent.removeChild(oldContainment, movedIndex);
      ClassifierInstance<?> newParent = trackedInstance(event.newParent, oldParent);
      if (newParent == null) {
        // Moved out of the nodes we are monitoring
        unmonitorTree(moved);
      } else {
        replaceChild(newParent, event.newContainment, event.newIndex, event.replacedChild, moved);
      }
    }
  }

  /**
   * Replaces the child {@code replacedChild} (expected at {@code index}) of the given containment
   * of {@code parent} with {@code newChild}, and stops monitoring the replaced child.
   */
  private void replaceChild(
      @NotNull ClassifierInstance<?> parent,
      @NotNull MetaPointer containmentMetaPointer,
      int index,
      @NotNull String replacedChild,
      @NotNull Node newChild) {
    Containment containment = requireContainment(parent, containmentMetaPointer);
    List<? extends Node> children = parent.getChildren(containment);
    int replacedIndex = requireNodeIndex(children, index, replacedChild, parent);
    Node replaced = children.get(replacedIndex);
    parent.removeChild(containment, replacedIndex);
    unmonitorTree(replaced);
    parent.addChild(containment, newChild, replacedIndex);
    monitorTree(newChild);
  }

  private void onAnnotationAdded(@NotNull AnnotationAdded event) {
    forEachNode(
        event.parent,
        instance -> {
          AnnotationInstance annotation =
              (AnnotationInstance)
                  serialization
                      .deserializeSerializationChunk(
                          withSerializationFormatVersion(event.newAnnotation))
                      .get(0);
          List<AnnotationInstance> annotations = instance.getAnnotations();
          if (event.index < annotations.size()
              && Objects.equals(annotations.get(event.index).getID(), annotation.getID())) {
            // Already present, e.g. because the change has been applied locally
            return;
          }
          instance.addAnnotation(event.index, annotation);
          monitorTree(annotation);
        });
  }

  private void onAnnotationDeleted(@NotNull AnnotationDeleted event) {
    forEachNode(
        event.parent,
        instance -> {
          List<AnnotationInstance> annotations = instance.getAnnotations();
          int index = indexOfAnnotation(annotations, event.index, event.deletedAnnotation);
          if (index == -1) {
            // Already removed, e.g. because the change has been applied locally
            return;
          }
          AnnotationInstance deleted = annotations.get(index);
          instance.removeAnnotation(deleted);
          unmonitorTree(deleted);
        });
  }

  /**
   * Replaces the annotation at {@code event.index} of every local copy of {@code event.parent} with
   * the annotation carried by the event, preserving the position of the other annotations.
   */
  private void onAnnotationReplaced(@NotNull AnnotationReplaced event) {
    Objects.requireNonNull(event, "event must not be null");
    forEachNode(
        event.parent,
        instance -> {
          List<AnnotationInstance> annotations = instance.getAnnotations();
          if (event.index >= annotations.size()
              || !event.replacedAnnotation.equals(annotations.get(event.index).getID())) {
            throw new IllegalStateException(
                "Annotation "
                    + event.replacedAnnotation
                    + " not found at index "
                    + event.index
                    + " of "
                    + instance);
          }
          AnnotationInstance newAnnotation =
              (AnnotationInstance)
                  serialization
                      .deserializeSerializationChunk(
                          withSerializationFormatVersion(event.newAnnotation))
                      .get(0);
          AnnotationInstance replaced = annotations.get(event.index);
          instance.removeAnnotation(replaced);
          unmonitorTree(replaced);
          instance.addAnnotation(event.index, newAnnotation);
          monitorTree(newAnnotation);
        });
  }

  private void onAnnotationMovedInSameParent(@NotNull AnnotationMovedInSameParent event) {
    for (ClassifierInstance<?> instance : trackedInstances(event.parent)) {
      List<AnnotationInstance> annotations = instance.getAnnotations();
      AnnotationInstance moved =
          annotations.get(
              requireAnnotationIndex(annotations, event.oldIndex, event.movedAnnotation, instance));
      instance.removeAnnotation(moved);
      instance.addAnnotation(event.oldIndex + event.indexOffset, moved);
    }
  }

  private void onAnnotationMovedFromOtherParent(@NotNull AnnotationMovedFromOtherParent event) {
    for (ClassifierInstance<?> oldParent : trackedInstances(event.oldParent)) {
      List<AnnotationInstance> annotations = oldParent.getAnnotations();
      AnnotationInstance moved =
          annotations.get(
              requireAnnotationIndex(
                  annotations, event.oldIndex, event.movedAnnotation, oldParent));
      oldParent.removeAnnotation(moved);
      ClassifierInstance<?> newParent = trackedInstance(event.newParent, oldParent);
      if (newParent == null) {
        // Moved out of the nodes we are monitoring
        unmonitorTree(moved);
      } else {
        newParent.addAnnotation(event.newIndex, moved);
      }
    }
  }

  /**
   * Moves an annotation within the same parent, replacing the annotation initially found at {@code
   * oldIndex + indexOffset}, which is deleted. The indexes are interpreted as for {@link
   * #onChildMovedAndReplacedInSameContainmentInSameParent}.
   */
  private void onAnnotationMovedAndReplacedInSameParent(
      @NotNull AnnotationMovedAndReplacedInSameParent event) {
    for (ClassifierInstance<?> instance : trackedInstances(event.parent)) {
      List<AnnotationInstance> annotations = instance.getAnnotations();
      int movedIndex =
          requireAnnotationIndex(annotations, event.oldIndex, event.movedAnnotation, instance);
      int replacedIndex =
          requireAnnotationIndex(
              annotations, event.oldIndex + event.indexOffset, event.replacedAnnotation, instance);
      AnnotationInstance moved = annotations.get(movedIndex);
      AnnotationInstance replaced = annotations.get(replacedIndex);
      instance.removeAnnotation(replaced);
      unmonitorTree(replaced);
      instance.removeAnnotation(moved);
      instance.addAnnotation(replacedIndex > movedIndex ? replacedIndex - 1 : replacedIndex, moved);
    }
  }

  private void onAnnotationMovedAndReplacedFromOtherParent(
      @NotNull AnnotationMovedAndReplacedFromOtherParent event) {
    ClassifierInstance<?>[] oldParents = trackedInstances(event.oldParent);
    if (oldParents.length == 0) {
      // The moved annotation is not known locally: we can only delete the replaced one
      for (ClassifierInstance<?> newParent : trackedInstances(event.newParent)) {
        List<AnnotationInstance> annotations = newParent.getAnnotations();
        AnnotationInstance replaced =
            annotations.get(
                requireAnnotationIndex(
                    annotations, event.newIndex, event.replacedAnnotation, newParent));
        newParent.removeAnnotation(replaced);
        unmonitorTree(replaced);
      }
      return;
    }
    for (ClassifierInstance<?> oldParent : oldParents) {
      List<AnnotationInstance> oldAnnotations = oldParent.getAnnotations();
      AnnotationInstance moved =
          oldAnnotations.get(
              requireAnnotationIndex(
                  oldAnnotations, event.oldIndex, event.movedAnnotation, oldParent));
      // The moved annotation is detached first, as its old parent may be among the deleted nodes
      oldParent.removeAnnotation(moved);
      ClassifierInstance<?> newParent = trackedInstance(event.newParent, oldParent);
      if (newParent == null) {
        // Moved out of the nodes we are monitoring
        unmonitorTree(moved);
        continue;
      }
      List<AnnotationInstance> newAnnotations = newParent.getAnnotations();
      int replacedIndex =
          requireAnnotationIndex(
              newAnnotations, event.newIndex, event.replacedAnnotation, newParent);
      AnnotationInstance replaced = newAnnotations.get(replacedIndex);
      newParent.removeAnnotation(replaced);
      unmonitorTree(replaced);
      newParent.addAnnotation(replacedIndex, moved);
      monitorTree(moved);
    }
  }

  /** Tracks {@code root} and all its descendants, including annotations. */
  private void monitorTree(@NotNull ClassifierInstance<?> root) {
    List<ClassifierInstance<?>> instances = new ArrayList<>();
    ClassifierInstance.collectSelfAndDescendants(root, true, instances);
    for (ClassifierInstance<?> instance : instances) {
      register(instance);
    }
  }

  /**
   * Changes the classifier of every local copy of the node.
   *
   * <p>{@link DynamicNode}s and {@link DynamicAnnotationInstance}s are updated in place: they keep
   * their identity, position, and the values of the features whose key is shared by the old and the
   * new classifier (as the repository does, feature values are not dropped). The new classifier
   * must belong to a language registered through {@link #registerLanguage(Language)}.
   *
   * <p>The classifier of other instances (e.g., instances of generated classes) is determined by
   * their Java class, and it cannot be changed: for them {@link
   * #onClassifierChangedForTypedInstance(ClassifierInstance, ClassifierChanged)} is invoked.
   */
  private void onClassifierChanged(@NotNull ClassifierChanged event) {
    for (ClassifierInstance<?> instance : trackedInstances(event.node)) {
      if (instance instanceof DynamicNode) {
        ((DynamicNode) instance)
            .setConcept(serialization.getClassifierResolver().resolveConcept(event.newClassifier));
      } else if (instance instanceof DynamicAnnotationInstance) {
        ((DynamicAnnotationInstance) instance)
            .setAnnotation(
                serialization.getClassifierResolver().resolveAnnotation(event.newClassifier));
      } else {
        onClassifierChangedForTypedInstance(instance, event);
      }
    }
  }

  /**
   * Invoked when the classifier of a local instance which is not a {@link DynamicNode} or a {@link
   * DynamicAnnotationInstance} (e.g., an instance of a generated class) has been changed in the
   * repository. Such instances cannot change their classifier: subclasses can override this method
   * to replace the instance with a new one in its parent (calling {@link #monitorNode(Node)} on the
   * replacement), or to reload the partition.
   *
   * @throws UnsupportedOperationException by default
   */
  protected void onClassifierChangedForTypedInstance(
      @NotNull ClassifierInstance<?> instance, @NotNull ClassifierChanged event) {
    throw new UnsupportedOperationException(
        "Cannot change the classifier of "
            + instance.getClass().getName()
            + " instance "
            + event.node
            + " to "
            + event.newClassifier
            + ": override onClassifierChangedForTypedInstance to support it");
  }

  /**
   * Invoked when an {@link ErrorEvent} is received, including when it has been caused by a command
   * sent by this client. If the failed command described a change already applied locally, the
   * local model is no longer in sync with the repository.
   *
   * @throws ErrorEventReceivedException by default
   */
  protected void onErrorEvent(@NotNull ErrorEvent event) {
    Objects.requireNonNull(event, "event must not be null");
    throw new ErrorEventReceivedException(event.errorCode, event.message);
  }

  /**
   * Invoked when a {@link PartitionAdded} event is received, e.g. because this participation
   * created the partition or follows the creation of partitions (see {@link
   * #sendSubscribeToChangingPartitionsRequest} and {@link
   * #sendInformAboutChangingPartitionsRequest}). The default implementation does nothing: the
   * client does not create local nodes for new partitions.
   */
  protected void onPartitionAdded(@NotNull PartitionAdded event) {}

  /**
   * Invoked when a {@link PartitionDeleted} event is received. The default implementation does
   * nothing.
   */
  protected void onPartitionDeleted(@NotNull PartitionDeleted event) {}

  /**
   * Invoked when a {@link CustomEvent} is received. The default implementation ignores it, as the
   * specification recommends for custom events the client does not understand.
   */
  protected void onCustomEvent(@NotNull CustomEvent event) {}

  /** Applies {@code action} to every live local instance tracked under {@code nodeId}. */
  private void forEachNode(
      @NotNull String nodeId, @NotNull java.util.function.Consumer<ClassifierInstance<?>> action) {
    Set<WeakReference<ClassifierInstance<?>>> refs = nodes.get(nodeId);
    if (refs == null) return;
    for (WeakReference<ClassifierInstance<?>> ref : refs) {
      ClassifierInstance<?> instance = ref.get();
      if (instance != null) action.accept(instance);
    }
  }

  private static final ClassifierInstance<?>[] NO_INSTANCES = new ClassifierInstance<?>[0];

  /**
   * A snapshot of the live local instances tracked under {@code nodeId}, which can be iterated
   * while the tracked instances are modified.
   */
  private @NotNull ClassifierInstance<?>[] trackedInstances(@NotNull String nodeId) {
    Set<WeakReference<ClassifierInstance<?>>> refs = nodes.get(nodeId);
    if (refs == null || refs.isEmpty()) return NO_INSTANCES;
    ClassifierInstance<?>[] result = new ClassifierInstance<?>[refs.size()];
    int count = 0;
    for (WeakReference<ClassifierInstance<?>> ref : refs) {
      ClassifierInstance<?> instance = ref.get();
      if (instance != null) result[count++] = instance;
    }
    return count == result.length ? result : Arrays.copyOf(result, count);
  }

  /**
   * A live local instance tracked under {@code nodeId}, preferring one in the same tree as {@code
   * sibling} when several local copies are tracked.
   */
  private @Nullable ClassifierInstance<?> trackedInstance(
      @NotNull String nodeId, @NotNull ClassifierInstance<?> sibling) {
    ClassifierInstance<?>[] instances = trackedInstances(nodeId);
    if (instances.length <= 1) return instances.length == 0 ? null : instances[0];
    ClassifierInstance<?> root = rootOf(sibling);
    for (ClassifierInstance<?> instance : instances) {
      if (rootOf(instance) == root) return instance;
    }
    return instances[0];
  }

  private static @NotNull ClassifierInstance<?> rootOf(@NotNull ClassifierInstance<?> instance) {
    ClassifierInstance<?> current = instance;
    while (current.getParent() != null) current = current.getParent();
    return current;
  }

  /**
   * The index of the node with the given id, looked for first at {@code expectedIndex}, or -1 if
   * not found.
   */
  private static int indexOfNode(
      @NotNull List<? extends ClassifierInstance<?>> nodes,
      int expectedIndex,
      @NotNull String nodeId) {
    if (expectedIndex >= 0
        && expectedIndex < nodes.size()
        && nodeId.equals(nodes.get(expectedIndex).getID())) {
      return expectedIndex;
    }
    for (int i = 0; i < nodes.size(); i++) {
      if (nodeId.equals(nodes.get(i).getID())) return i;
    }
    return -1;
  }

  private static int indexOfAnnotation(
      @NotNull List<AnnotationInstance> annotations, int expectedIndex, @NotNull String id) {
    return indexOfNode(annotations, expectedIndex, id);
  }

  private static int requireNodeIndex(
      @NotNull List<? extends ClassifierInstance<?>> nodes,
      int expectedIndex,
      @NotNull String nodeId,
      @NotNull ClassifierInstance<?> parent) {
    int index = indexOfNode(nodes, expectedIndex, nodeId);
    if (index == -1) {
      throw new IllegalStateException(
          "Node " + nodeId + " not found at index " + expectedIndex + " of " + parent);
    }
    return index;
  }

  private static int requireAnnotationIndex(
      @NotNull List<AnnotationInstance> annotations,
      int expectedIndex,
      @NotNull String id,
      @NotNull ClassifierInstance<?> parent) {
    return requireNodeIndex(annotations, expectedIndex, id, parent);
  }

  private static @NotNull Containment requireContainment(
      @NotNull ClassifierInstance<?> instance, @NotNull MetaPointer metaPointer) {
    Containment containment = instance.getClassifier().getContainmentByMetaPointer(metaPointer);
    if (containment == null) {
      throw new IllegalStateException(
          "Containment not found for " + instance + " using metapointer " + metaPointer);
    }
    return containment;
  }

  private static @NotNull Reference requireReference(
      @NotNull ClassifierInstance<?> instance, @NotNull MetaPointer metaPointer) {
    Reference reference = instance.getClassifier().getReferenceByMetaPointer(metaPointer);
    if (reference == null) {
      throw new IllegalStateException(
          "Reference not found for " + instance + " using metapointer " + metaPointer);
    }
    return reference;
  }

  /**
   * Represents the participation state of a user or entity in a system.
   *
   * <p>This enum defines the various states that indicate whether a user or entity is connected,
   * disconnected, or signed off from a system or session.
   */
  public enum ParticipationState {
    NOT_CONNECTED,
    CONNECTED,
    SIGNED_OFF,
  }

  private class MonitoringObserver implements PartitionObserver {

    public boolean paused = false;

    @Override
    public void propertyChanged(
        @NotNull ClassifierInstance<?> classifierInstance,
        @NotNull Property property,
        @Nullable Object oldValue,
        @Nullable Object newValue) {
      Objects.requireNonNull(classifierInstance, "classifierInstance must not be null");
      Objects.requireNonNull(property, "property must not be null");
      if (paused) return;
      DataType<?> type = property.getType();
      String serializedNew =
          newValue != null && type != null
              ? serialization.getPrimitiveValuesSerialization().serialize(type.getID(), newValue)
              : null;
      MetaPointer mp = property.toMetaPointer();
      String nodeId = classifierInstance.getID();
      if (serializedNew == null) {
        // The protocol represents unsetting a property as its deletion: values are never null
        if (oldValue != null) {
          sendLocallyAppliedCommand(commandId -> new DeleteProperty(commandId, nodeId, mp));
        }
      } else if (oldValue == null) {
        sendLocallyAppliedCommand(
            commandId -> new AddProperty(commandId, nodeId, mp, serializedNew));
      } else {
        sendLocallyAppliedCommand(
            commandId -> new ChangeProperty(commandId, nodeId, mp, serializedNew));
      }
    }

    @Override
    public void childAdded(
        @NotNull ClassifierInstance<?> classifierInstance,
        @NotNull Containment containment,
        int index,
        @NotNull Node newChild) {
      Objects.requireNonNull(classifierInstance, "classifierInstance must not be null");
      Objects.requireNonNull(containment, "containment must not be null");
      Objects.requireNonNull(newChild, "newChild must not be null");
      if (paused) return;
      if (newChild.getID() == null) {
        throw new IllegalStateException("Child id must not be null");
      }
      SerializationChunk chunk = serialization.serializeTreeToSerializationChunk(newChild);
      monitorTree(newChild);
      sendLocallyAppliedCommand(
          commandId ->
              new AddChild(
                  commandId,
                  classifierInstance.getID(),
                  chunk,
                  containment.toMetaPointer(),
                  index));
    }

    @Override
    public void childRemoved(
        @NotNull ClassifierInstance<?> classifierInstance,
        @NotNull Containment containment,
        int index,
        @NotNull Node removedChild) {
      if (paused) return;
      Objects.requireNonNull(removedChild, "removedChild must not be null");
      String removedChildId = removedChild.getID();
      Objects.requireNonNull(removedChildId, "removedChildId must not be null");
      unmonitorTree(removedChild);
      sendLocallyAppliedCommand(
          commandId ->
              new DeleteChild(
                  commandId,
                  classifierInstance.getID(),
                  containment.toMetaPointer(),
                  index,
                  removedChildId));
    }

    @Override
    public void annotationAdded(
        @NotNull ClassifierInstance<?> node, int index, @NotNull AnnotationInstance newAnnotation) {
      if (paused) return;
      SerializationChunk chunk = serialization.serializeTreeToSerializationChunk(newAnnotation);
      monitorTree(newAnnotation);
      sendLocallyAppliedCommand(
          commandId -> new AddAnnotation(commandId, node.getID(), chunk, index));
    }

    @Override
    public void annotationRemoved(
        @NotNull ClassifierInstance<?> node,
        int index,
        @NotNull AnnotationInstance removedAnnotation) {
      if (paused) return;
      unmonitorTree(removedAnnotation);
      sendLocallyAppliedCommand(
          commandId ->
              new DeleteAnnotation(commandId, node.getID(), index, removedAnnotation.getID()));
    }

    @Override
    public void referenceValueAdded(
        @NotNull ClassifierInstance<?> classifierInstance,
        @NotNull Reference reference,
        int index,
        @NotNull ReferenceValue referenceValue) {
      Objects.requireNonNull(classifierInstance, "classifierInstance must not be null");
      Objects.requireNonNull(reference, "reference must not be null");
      Objects.requireNonNull(referenceValue, "referenceValue must not be null");
      if (paused) return;
      sendLocallyAppliedCommand(
          commandId ->
              new AddReference(
                  commandId,
                  classifierInstance.getID(),
                  reference.toMetaPointer(),
                  index,
                  referenceValue.getReferredID(),
                  referenceValue.getResolveInfo()));
    }

    @Override
    public void referenceValueChanged(
        @NotNull ClassifierInstance<?> classifierInstance,
        @NotNull Reference reference,
        int index,
        @Nullable String oldReferred,
        @Nullable String oldResolveInfo,
        @Nullable String newReferred,
        @Nullable String newResolveInfo) {
      Objects.requireNonNull(classifierInstance, "classifierInstance must not be null");
      Objects.requireNonNull(reference, "reference must not be null");
      if (paused) return;
      sendLocallyAppliedCommand(
          commandId ->
              new ChangeReference(
                  commandId,
                  classifierInstance.getID(),
                  reference.toMetaPointer(),
                  index,
                  oldReferred,
                  oldResolveInfo,
                  newReferred,
                  newResolveInfo));
    }

    @Override
    public void referenceValueRemoved(
        @NotNull ClassifierInstance<?> classifierInstance,
        @NotNull Reference reference,
        int index,
        @NotNull ReferenceValue referenceValue) {
      Objects.requireNonNull(classifierInstance, "classifierInstance must not be null");
      Objects.requireNonNull(reference, "reference must not be null");
      Objects.requireNonNull(referenceValue, "referenceValue must not be null");
      if (paused) return;
      sendLocallyAppliedCommand(
          commandId ->
              new DeleteReference(
                  commandId,
                  classifierInstance.getID(),
                  reference.toMetaPointer(),
                  index,
                  referenceValue.getReferredID(),
                  referenceValue.getResolveInfo()));
    }
  }
}
