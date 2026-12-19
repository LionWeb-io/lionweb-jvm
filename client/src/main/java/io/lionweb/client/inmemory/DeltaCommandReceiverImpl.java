package io.lionweb.client.inmemory;

import com.google.gson.JsonObject;
import io.lionweb.client.delta.CommandSource;
import io.lionweb.client.delta.DeltaCommandReceiver;
import io.lionweb.client.delta.SplitMessageAssembly;
import io.lionweb.client.delta.messages.AdditionalInfo;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.SplittableDeltaCommand;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.CompositeCommand;
import io.lionweb.client.delta.messages.commands.ContinuedCommand;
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
import io.lionweb.client.delta.messages.events.CustomErrorCode;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.NoOp;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.annotations.*;
import io.lionweb.client.delta.messages.events.children.*;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.events.partitions.PartitionDeleted;
import io.lionweb.client.delta.messages.events.properties.PropertyAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.events.properties.PropertyDeleted;
import io.lionweb.client.delta.messages.events.references.ReferenceAdded;
import io.lionweb.client.delta.messages.events.references.ReferenceChanged;
import io.lionweb.client.delta.messages.events.references.ReferenceDeleted;
import io.lionweb.client.inmemory.ParticipationManager.Participation;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedContainmentValue;
import io.lionweb.serialization.data.SerializedReferenceValue;
import java.util.*;
import java.util.concurrent.locks.Lock;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Implementation of {@link DeltaCommandReceiver} that receives commands from the server and applies
 * them to the in-memory server.
 *
 * <p>Each command is transactional: it is first checked against the current content of the
 * repository, without changing it, and only if it is valid it is applied. A command which is
 * rejected leaves the repository unchanged, and it is answered with an error event sent to the
 * participation which issued it.
 *
 * <p>The new trees added by a command (as a new child, a new annotation or a replacement) are
 * checked by the same code used by the bulk API ({@link RepositoryData#validateNewTree}), so they
 * are subject to the same tree invariants. The rest of each command is checked here, and then
 * applied through {@link RepositoryData}, which keeps the classifier index up to date.
 *
 * <p>Commands are executed while holding the write lock of the repository, so that they are
 * serialized with each other and with the bulk commands. The events produced by a command are sent
 * while still holding the lock, so that they are sent in the order in which the commands have been
 * applied.
 */
class DeltaCommandReceiverImpl implements DeltaCommandReceiver {
  private final @NotNull DeltaSession session;
  private final @NotNull InMemoryServer inMemoryServer;
  private final @NotNull ParticipationManager participationManager;

  /**
   * The participation which sent the command being executed. It is set while holding the write lock
   * of the repository.
   */
  private @Nullable Participation sender;

  /**
   * While the parts of a composite command are executed: where their events are collected. Null
   * otherwise. It is set while holding the write lock of the repository.
   */
  private @Nullable ParticipationManager.CompositeEvents composite;

  /**
   * The additional infos of the command being executed which are to be copied to the events it
   * causes ({@code distribute} true), or null if there are none: the common case, which costs
   * nothing. It is set while holding the write lock of the repository.
   */
  private @Nullable List<AdditionalInfo> distributedInfos;

  /**
   * Whether the top-level command being executed did not change anything, and has been answered
   * with a {@link NoOp} event. It is set while holding the write lock of the repository.
   */
  private boolean noOp;

  DeltaCommandReceiverImpl(@NotNull DeltaSession session, @NotNull InMemoryServer inMemoryServer) {
    this.session = session;
    this.inMemoryServer = inMemoryServer;
    this.participationManager = inMemoryServer.participationManager(session.repositoryName);
  }

  /**
   * Executes a command on behalf of the participation bound to the connection. The participation id
   * is the one the client believes to be bound to the connection: if it is not, the command is
   * rejected with an {@code invalidParticipation} error.
   */
  @Override
  public void receiveCommand(@NotNull String participationId, @NotNull DeltaCommand command) {
    Objects.requireNonNull(participationId, "participationId must not be null");
    execute(participationId, command);
  }

  /** Executes a command on behalf of the participation bound to the connection. */
  @Override
  public void receiveCommand(@NotNull DeltaCommand command) {
    execute(null, command);
  }

  private void execute(@Nullable String claimedParticipationId, @NotNull DeltaCommand command) {
    Objects.requireNonNull(command, "command must not be null");
    RepositoryData data = inMemoryServer.getRepository(session.repositoryName);
    Lock lock = data.lock.writeLock();
    lock.lock();
    try {
      Participation participation = session.participation;
      if (!participationManager.isActive(participation)
          || (claimedParticipationId != null && !claimedParticipationId.equals(participation.id))) {
        sendInvalidParticipation(participation, claimedParticipationId);
        return;
      }
      sender = participation;
      try {
        DeltaCommand complete = reassemble(command);
        if (complete == null) {
          return;
        }
        CommandSource source = new CommandSource(participation.id, complete.commandId);
        noOp = false;
        try {
          execute(complete, data, source);
          if (!noOp) {
            data.bumpVersion();
          }
        } catch (InvalidCommandException e) {
          // The error event, too, results from the command
          distributedInfos = distributedInfos(complete);
          sendError(e.errorCode, e.getMessage(), source, e.data);
        } catch (BulkCommandException e) {
          distributedInfos = distributedInfos(complete);
          sendError(errorCodeFor(e.getKind()), e.getMessage(), source, bulkData(e));
        }
      } finally {
        sender = null;
        distributedInfos = null;
      }
    } finally {
      lock.unlock();
    }
  }

  //
  // Split commands
  //

  /**
   * Handles split commands and their continued chunks. A split command is kept, without executing
   * it, until its last continued chunk is received; any other command received meanwhile interrupts
   * it, and the split command is then discarded.
   *
   * @return the command to execute now: the command itself, or the reassembled split command
   *     completed by it; null if there is nothing to execute (yet)
   */
  private @Nullable DeltaCommand reassemble(@NotNull DeltaCommand command) {
    SplitMessageAssembly<SplittableDeltaCommand> pending = session.pendingSplitCommand;
    if (command instanceof ContinuedCommand) {
      ContinuedCommand continued = (ContinuedCommand) command;
      CommandSource source =
          new CommandSource(Objects.requireNonNull(sender).id, command.commandId);
      if (pending == null) {
        sendError(
            StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE.code,
            "ContinuedCommand received for command "
                + continued.commandId
                + " while no split command is pending",
            source);
        return null;
      }
      if (!pending.getMessage().commandId.equals(continued.commandId)) {
        sendError(
            StandardErrorCode.UNKNOWN_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK.code,
            "ContinuedCommand received for command "
                + continued.commandId
                + " while the pending split command is "
                + pending.getMessage().commandId,
            source);
        return null;
      }
      StandardErrorCode errorCode =
          pending.add(
              continued.continuedChunkSequenceNumber,
              continued.chunk,
              continued.continuedChunkCompleted);
      if (errorCode != null) {
        if (errorCode != StandardErrorCode.DUPLICATE_CONTINUED_CHUNK) {
          // The split command cannot be completed any more
          session.pendingSplitCommand = null;
        }
        sendError(
            errorCode.code,
            "Invalid ContinuedCommand number "
                + continued.continuedChunkSequenceNumber
                + " for command "
                + continued.commandId,
            source);
        return null;
      }
      if (!pending.isCompleted()) {
        return null;
      }
      session.pendingSplitCommand = null;
      return pending.getCompletedMessage();
    }
    if (pending != null) {
      interruptSplitCommand(session, participationManager, command.commandId);
    }
    if (command instanceof SplittableDeltaCommand && ((SplittableDeltaCommand) command).isSplit()) {
      session.pendingSplitCommand = new SplitMessageAssembly<>((SplittableDeltaCommand) command);
      return null;
    }
    return command;
  }

  /**
   * Discards the split command pending on the connection, if any, because another message has been
   * received before its last continued chunk: an {@code interruptedContinuedChunk} error is sent to
   * the participation bound to the connection. It must be called while holding the write lock of
   * the repository.
   *
   * @param unexpectedMessage the id of the command or query interrupting the split command
   */
  static void interruptSplitCommand(
      @NotNull DeltaSession session,
      @NotNull ParticipationManager participationManager,
      @NotNull String unexpectedMessage) {
    SplitMessageAssembly<SplittableDeltaCommand> pending = session.pendingSplitCommand;
    if (pending == null) {
      return;
    }
    session.pendingSplitCommand = null;
    Participation participation = session.participation;
    if (!participationManager.isActive(participation)) {
      return;
    }
    String splitCommandId = pending.getMessage().commandId;
    participationManager.sendTo(
        participation,
        seqNum ->
            new ErrorEvent(
                    seqNum,
                    StandardErrorCode.INTERRUPTED_CONTINUED_CHUNK,
                    "The split command "
                        + splitCommandId
                        + " has been interrupted by "
                        + unexpectedMessage
                        + " before its last continued chunk: it has been discarded")
                .addSource(new CommandSource(participation.id, splitCommandId)));
  }

  /**
   * Answers a command received while no active participation is bound to the connection, or whose
   * participation is not the one bound to the connection.
   */
  private void sendInvalidParticipation(
      @Nullable Participation bound, @Nullable String claimedParticipationId) {
    String message =
        "Invalid participation: "
            + (claimedParticipationId != null
                ? claimedParticipationId
                : "no participation is bound to the connection");
    if (participationManager.isActive(bound)) {
      participationManager.sendTo(
          bound,
          seqNum -> new ErrorEvent(seqNum, StandardErrorCode.INVALID_PARTICIPATION, message));
      return;
    }
    // There is no participation to number the event for
    ErrorEvent event = new ErrorEvent(0, StandardErrorCode.INVALID_PARTICIPATION, message);
    if (claimedParticipationId != null) {
      session.channel.sendEvent(claimedParticipationId, event);
    } else {
      session.channel.sendEvent(ignoredSequenceNumber -> event);
    }
  }

  /**
   * Validates and applies the command, then sends the events it produces (or, within a composite
   * command, collects them).
   *
   * @throws InvalidCommandException or {@link BulkCommandException} if the command is invalid: in
   *     such case nothing has been changed
   */
  private void execute(
      @NotNull DeltaCommand command, @NotNull RepositoryData data, @NotNull CommandSource source) {
    List<AdditionalInfo> outerInfos = distributedInfos;
    distributedInfos = distributedInfos(command);
    try {
      dispatch(command, data, source);
    } finally {
      distributedInfos = outerInfos;
    }
  }

  /**
   * The additional infos of the command with {@code distribute} true, as they are copied to the
   * events (without the flag, which is valid only in commands), or null if there are none.
   */
  private static @Nullable List<AdditionalInfo> distributedInfos(@NotNull DeltaCommand command) {
    List<AdditionalInfo> infos = command.additionalInfos;
    if (infos.isEmpty()) {
      return null;
    }
    List<AdditionalInfo> distributed = null;
    for (AdditionalInfo info : infos) {
      if (info.distribute) {
        if (distributed == null) {
          distributed = new ArrayList<>(infos.size());
        }
        distributed.add(new AdditionalInfo(info.kind, false, info.message, info.data));
      }
    }
    return distributed;
  }

  private void dispatch(
      @NotNull DeltaCommand command, @NotNull RepositoryData data, @NotNull CommandSource source) {
    if (command instanceof ChangeProperty)
      handleChangeProperty((ChangeProperty) command, data, source);
    else if (command instanceof AddChild) handleAddChild((AddChild) command, data, source);
    else if (command instanceof DeleteChild) handleDeleteChild((DeleteChild) command, data, source);
    else if (command instanceof AddReference)
      handleAddReference((AddReference) command, data, source);
    else if (command instanceof AddAnnotation)
      handleAddAnnotation((AddAnnotation) command, data, source);
    else if (command instanceof DeleteAnnotation)
      handleDeleteAnnotation((DeleteAnnotation) command, data, source);
    else if (command instanceof MoveAnnotationInSameParent)
      handleMoveAnnotationInSameParent((MoveAnnotationInSameParent) command, data, source);
    else if (command instanceof MoveAnnotationFromOtherParent)
      handleMoveAnnotationFromOtherParent((MoveAnnotationFromOtherParent) command, data, source);
    else if (command instanceof ReplaceAnnotation)
      handleReplaceAnnotation((ReplaceAnnotation) command, data, source);
    else if (command instanceof MoveChildInSameContainmentInSameParent)
      handleMoveChildInSameContainmentInSameParent(
          (MoveChildInSameContainmentInSameParent) command, data, source);
    else if (command instanceof MoveChildFromOtherContainmentInSameParent)
      handleMoveChildFromOtherContainmentInSameParent(
          (MoveChildFromOtherContainmentInSameParent) command, data, source);
    else if (command instanceof MoveChildFromContainmentInOtherParent)
      handleMoveChildFromContainmentInOtherParent(
          (MoveChildFromContainmentInOtherParent) command, data, source);
    else if (command instanceof ReplaceChild)
      handleReplaceChild((ReplaceChild) command, data, source);
    else if (command instanceof AddProperty) handleAddProperty((AddProperty) command, data, source);
    else if (command instanceof DeleteProperty)
      handleDeleteProperty((DeleteProperty) command, data, source);
    else if (command instanceof ChangeReference)
      handleChangeReference((ChangeReference) command, data, source);
    else if (command instanceof DeleteReference)
      handleDeleteReference((DeleteReference) command, data, source);
    else if (command instanceof MoveAndReplaceChildFromContainmentInOtherParent)
      handleMoveAndReplaceChildFromContainmentInOtherParent(
          (MoveAndReplaceChildFromContainmentInOtherParent) command, data, source);
    else if (command instanceof MoveAndReplaceChildFromOtherContainmentInSameParent)
      handleMoveAndReplaceChildFromOtherContainmentInSameParent(
          (MoveAndReplaceChildFromOtherContainmentInSameParent) command, data, source);
    else if (command instanceof MoveAndReplaceChildInSameContainmentInSameParent)
      handleMoveAndReplaceChildInSameContainmentInSameParent(
          (MoveAndReplaceChildInSameContainmentInSameParent) command, data, source);
    else if (command instanceof MoveAndReplaceAnnotationFromOtherParent)
      handleMoveAndReplaceAnnotationFromOtherParent(
          (MoveAndReplaceAnnotationFromOtherParent) command, data, source);
    else if (command instanceof MoveAndReplaceAnnotationInSameParent)
      handleMoveAndReplaceAnnotationInSameParent(
          (MoveAndReplaceAnnotationInSameParent) command, data, source);
    else if (command instanceof ChangeClassifier)
      handleChangeClassifier((ChangeClassifier) command, data, source);
    else if (command instanceof AddPartition)
      handleAddPartition((AddPartition) command, data, source);
    else if (command instanceof DeletePartition)
      handleDeletePartition((DeletePartition) command, data, source);
    else if (command instanceof CompositeCommand)
      handleCompositeCommand((CompositeCommand) command, data, source);
    else if (command instanceof CustomCommand)
      throw new InvalidCommandException(
          StandardErrorCode.MESSAGE_KIND_UNKNOWN,
          "Unknown message kind: " + ((CustomCommand) command).getMessageKind());
    else
      throw new InvalidCommandException(
          CustomErrorCode.NOT_IMPLEMENTED,
          "Unsupported command type: " + command.getClass().getName());
  }

  //
  // Composite commands
  //

  /**
   * Applies the parts of a composite command, in order, atomically: if any part is rejected, the
   * changes made by the previous parts are undone, and the composite command is rejected with the
   * error of that part (see SPEC_DEVIATIONS.md). The events of the parts are sent only once all the
   * parts have been applied, as one composite event per participation, containing only the parts
   * concerning it (all of them for the sender). Nested composite commands produce nested composite
   * events.
   */
  private void handleCompositeCommand(
      @NotNull CompositeCommand cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    // A composite command containing split commands or continued chunks is syntactically
    // incorrect: it is rejected before applying any part
    checkNoSplittable(cmd);
    ParticipationManager.CompositeEvents outer = composite;
    ParticipationManager.CompositeEvents events =
        participationManager.new CompositeEvents(source, distributedInfos);
    composite = events;
    if (outer == null) {
      data.beginUndoLog();
    }
    boolean applied = false;
    try {
      Participation participation = Objects.requireNonNull(sender);
      for (DeltaCommand part : cmd.parts) {
        try {
          execute(part, data, new CommandSource(participation.id, part.commandId));
        } catch (InvalidCommandException e) {
          throw partFailed(cmd, part, e.errorCode, e, e.data);
        } catch (BulkCommandException e) {
          throw partFailed(cmd, part, errorCodeFor(e.getKind()), e, bulkData(e));
        }
      }
      applied = true;
    } finally {
      composite = outer;
      if (outer == null) {
        if (applied) {
          data.commit();
        } else {
          data.rollback();
        }
      }
    }
    if (outer == null) {
      if (!participationManager.sendComposite(events)) {
        // No part caused any event (e.g. there are no parts, or all of them are nested composite
        // commands without parts): the sender still needs an event acknowledging the command
        sendNoOp(source);
      }
    } else {
      outer.addNested(events);
    }
  }

  private static @NotNull InvalidCommandException partFailed(
      @NotNull CompositeCommand cmd,
      @NotNull DeltaCommand part,
      @NotNull String errorCode,
      @NotNull RuntimeException cause,
      @Nullable String[] data) {
    if (cause instanceof InvalidCommandException && cause.getMessage().startsWith("Part ")) {
      // Already describing the failing part of a nested composite command
      return new InvalidCommandException(errorCode, cause.getMessage(), data);
    }
    return new InvalidCommandException(
        errorCode,
        "Part "
            + part.commandId
            + " of composite command "
            + cmd.commandId
            + " rejected, no part applied: "
            + cause.getMessage(),
        data);
  }

  /** Checks that no part of the composite command, at any depth, is split or continued. */
  private static void checkNoSplittable(@NotNull CompositeCommand cmd) {
    for (DeltaCommand part : cmd.parts) {
      if (part == null) {
        throw new InvalidCommandException(
            StandardErrorCode.MESSAGE_SYNTAX_INCORRECT,
            "Composite command " + cmd.commandId + " contains a part which is not a command");
      }
      if (part instanceof ContinuedCommand
          || (part instanceof SplittableDeltaCommand
              && ((SplittableDeltaCommand) part).isSplit())) {
        throw new InvalidCommandException(
            StandardErrorCode.COMPOSITE_COMMAND_CONTAINS_SPLITTABLE,
            "Composite command "
                + cmd.commandId
                + " contains the split or continued command "
                + part.commandId);
      }
      if (part instanceof CompositeCommand) {
        checkNoSplittable((CompositeCommand) part);
      }
    }
  }

  /**
   * The error code reported for a command rejected by the transactional code shared with the bulk
   * API.
   */
  static @NotNull String errorCodeFor(@NotNull BulkMessageKind kind) {
    switch (kind) {
      case NODE_ALREADY_EXISTS:
      case PARTITION_ALREADY_EXISTS:
        return StandardErrorCode.NODE_ALREADY_EXISTS.code;
      case DUPLICATE_NODE_ID:
        return StandardErrorCode.DUPLICATE_NODE_ID.code;
      case PARENT_MISSING:
      case ID_NOT_FOUND:
        return StandardErrorCode.UNKNOWN_NODE.code;
      case TREE_CYCLE:
        return StandardErrorCode.CIRCULAR_CONTAINMENT.code;
      case PARTITION_HAS_PARENT:
        return StandardErrorCode.INVALID_ANCHOR_NODE.code;
      case PARENT_MISMATCH:
      case NODE_HAS_MULTIPLE_PARENTS:
      case NODE_LISTED_MORE_THAN_ONCE:
        return StandardErrorCode.PARENT_CONTAINMENT_MISMATCH.code;
      default:
        return CustomErrorCode.INVALID_TREE;
    }
  }

  /** The data of a rejected bulk command, as alternating keys and values. */
  private static @NotNull String[] bulkData(@NotNull BulkCommandException e) {
    Map<String, String> map = e.getData();
    String[] data = new String[map.size() * 2];
    int i = 0;
    for (Map.Entry<String, String> entry : map.entrySet()) {
      data[i++] = entry.getKey();
      data[i++] = entry.getValue();
    }
    return data;
  }

  private void sendError(
      @NotNull String errorCode, @Nullable String message, @NotNull CommandSource source) {
    sendError(errorCode, message, source, null);
  }

  /**
   * Sends an error event attributed to the command that caused it. Error events are sent only to
   * the participation which issued the command (also within a composite command, which is rejected
   * as a whole). The details of the error are in an additional info whose kind is the error code.
   *
   * @param data the details of the error, as alternating keys and values; null values are omitted
   */
  private void sendError(
      @NotNull String errorCode,
      @Nullable String message,
      @NotNull CommandSource source,
      @Nullable String[] data) {
    List<AdditionalInfo> infos = distributedInfos;
    participationManager.sendTo(
        Objects.requireNonNull(sender),
        seqNum -> {
          ErrorEvent event = new ErrorEvent(seqNum, errorCode, message).addSource(source);
          if (data != null && data.length > 0) {
            event.additionalInfos.add(errorInfo(errorCode, event.message, data));
          }
          if (infos != null) {
            event.additionalInfos.addAll(infos);
          }
          return event;
        });
  }

  /** The additional info describing an error, with the given data. */
  static @NotNull AdditionalInfo errorInfo(
      @NotNull String errorCode, @NotNull String message, @NotNull String[] data) {
    JsonObject json = new JsonObject();
    for (int i = 0; i + 1 < data.length; i += 2) {
      if (data[i + 1] != null) {
        json.addProperty(data[i], data[i + 1]);
      }
    }
    return new AdditionalInfo(errorCode, false, message, json);
  }

  /**
   * Answers a command which did not change anything with a {@link NoOp} event, sent only to the
   * participation which issued the command (within a composite command, as one of its parts).
   */
  private void sendNoOp(@NotNull CommandSource source) {
    IntFunction<DeltaEvent> producer = withInfos(seqNum -> new NoOp(seqNum).addSource(source));
    Participation participation = Objects.requireNonNull(sender);
    if (composite != null) {
      composite.addToSender(participation, producer);
    } else {
      noOp = true;
      participationManager.sendTo(participation, producer);
    }
  }

  /** Adds the distributed additional infos of the command being executed to the event produced. */
  private @NotNull IntFunction<DeltaEvent> withInfos(@NotNull IntFunction<DeltaEvent> producer) {
    List<AdditionalInfo> infos = distributedInfos;
    if (infos == null) {
      return producer;
    }
    return seqNum -> {
      DeltaEvent event = producer.apply(seqNum);
      event.additionalInfos.addAll(infos);
      return event;
    };
  }

  /** The serialized form of a meta-pointer, as it appears in the additional infos of errors. */
  private static @NotNull String serialized(@Nullable MetaPointer metaPointer) {
    if (metaPointer == null) {
      return "null";
    }
    JsonObject json = new JsonObject();
    json.addProperty("language", metaPointer.getLanguage());
    json.addProperty("version", metaPointer.getVersion());
    json.addProperty("key", metaPointer.getKey());
    return json.toString();
  }

  //
  // Properties, references and classifier
  //

  private void handleChangeProperty(ChangeProperty cmd, RepositoryData data, CommandSource source) {
    SerializedClassifierInstance node = requireExistingNode(data, cmd.node, "node");
    String oldValue = requirePropertySet(node, cmd.property);
    if (oldValue.equals(cmd.newValue)) {
      sendNoOp(source);
      return;
    }
    data.willChange(node);
    node.setPropertyValue(cmd.property, cmd.newValue);
    String newValue = node.getPropertyValue(cmd.property);
    sendEventToSubscribers(
        partitionsOf(data, cmd.node),
        seqNum ->
            new PropertyChanged(seqNum, node.getID(), cmd.property, newValue, oldValue)
                .addSource(source));
  }

  private void handleAddProperty(
      @NotNull AddProperty cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance node = requireExistingNode(data, cmd.node, "node");
    String currentValue = node.getPropertyValue(cmd.property);
    if (currentValue != null) {
      throw new InvalidCommandException(
          StandardErrorCode.PROPERTY_ALREADY_SET,
          "Property " + cmd.property + " of node " + cmd.node + " is already set",
          "parent",
          cmd.node,
          "property",
          serialized(cmd.property),
          "value",
          currentValue);
    }
    data.willChange(node);
    node.setPropertyValue(cmd.property, cmd.newValue);
    sendEventToSubscribers(
        partitionsOf(data, cmd.node),
        seqNum ->
            new PropertyAdded(seqNum, cmd.node, cmd.property, cmd.newValue).addSource(source));
  }

  private void handleDeleteProperty(
      @NotNull DeleteProperty cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance node = requireExistingNode(data, cmd.node, "node");
    String oldValue = requirePropertySet(node, cmd.property);
    data.willChange(node);
    node.setPropertyValue(cmd.property, null);
    sendEventToSubscribers(
        partitionsOf(data, cmd.node),
        seqNum -> new PropertyDeleted(seqNum, cmd.node, cmd.property, oldValue).addSource(source));
  }

  private void handleAddReference(AddReference cmd, RepositoryData data, CommandSource source) {
    SerializedClassifierInstance node = requireExistingNode(data, cmd.parent, "parent");
    requireInsertionIndex(
        node.getReferenceValues(cmd.reference), cmd.index, cmd.parent, cmd.reference, "index");
    requireReferenceTarget(
        cmd.newReference, cmd.newResolveInfo, cmd.parent, cmd.reference, "newReference");
    data.willChange(node);
    node.addReferenceValue(
        cmd.reference,
        cmd.index,
        new SerializedReferenceValue.Entry(cmd.newReference, cmd.newResolveInfo));
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ReferenceAdded(
                    seqNum,
                    cmd.parent,
                    cmd.reference,
                    cmd.index,
                    cmd.newReference,
                    cmd.newResolveInfo)
                .addSource(source));
  }

  private void handleChangeReference(
      @NotNull ChangeReference cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance node = requireExistingNode(data, cmd.parent, "parent");
    List<SerializedReferenceValue.Entry> current = node.getReferenceValues(cmd.reference);
    requireReferenceSet(current, cmd.parent, cmd.reference);
    requireIndex(current, cmd.index, cmd.parent, cmd.reference, "index");
    requireReferenceTarget(
        cmd.newReference, cmd.newResolveInfo, cmd.parent, cmd.reference, "newReference");
    SerializedReferenceValue.Entry oldEntry = current.get(cmd.index);
    requireReferenceAt(
        oldEntry, cmd.oldReference, cmd.oldResolveInfo, cmd.parent, cmd.reference, cmd.index);
    if (Objects.equals(oldEntry.getReference(), cmd.newReference)
        && Objects.equals(oldEntry.getResolveInfo(), cmd.newResolveInfo)) {
      sendNoOp(source);
      return;
    }
    List<SerializedReferenceValue.Entry> entries = new ArrayList<>(current);
    entries.set(
        cmd.index, new SerializedReferenceValue.Entry(cmd.newReference, cmd.newResolveInfo));
    data.willChange(node);
    node.setReferenceValue(cmd.reference, entries);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ReferenceChanged(
                    seqNum,
                    cmd.parent,
                    cmd.reference,
                    cmd.index,
                    cmd.newReference,
                    cmd.newResolveInfo,
                    cmd.oldReference,
                    cmd.oldResolveInfo)
                .addSource(source));
  }

  private void handleDeleteReference(
      @NotNull DeleteReference cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance node = requireExistingNode(data, cmd.parent, "parent");
    List<SerializedReferenceValue.Entry> current = node.getReferenceValues(cmd.reference);
    requireReferenceSet(current, cmd.parent, cmd.reference);
    requireIndex(current, cmd.index, cmd.parent, cmd.reference, "index");
    requireReferenceTarget(
        cmd.deletedReference,
        cmd.deletedResolveInfo,
        cmd.parent,
        cmd.reference,
        "deletedReference");
    requireReferenceAt(
        current.get(cmd.index),
        cmd.deletedReference,
        cmd.deletedResolveInfo,
        cmd.parent,
        cmd.reference,
        cmd.index);
    List<SerializedReferenceValue.Entry> entries = new ArrayList<>(current);
    entries.remove(cmd.index);
    data.willChange(node);
    node.setReferenceValue(cmd.reference, entries);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ReferenceDeleted(
                    seqNum,
                    cmd.parent,
                    cmd.reference,
                    cmd.index,
                    cmd.deletedReference,
                    cmd.deletedResolveInfo)
                .addSource(source));
  }

  private void handleChangeClassifier(
      @NotNull ChangeClassifier cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance node = requireExistingNode(data, cmd.node, "node");
    MetaPointer oldClassifier = node.getClassifier();
    if (oldClassifier.equals(cmd.newClassifier)) {
      sendNoOp(source);
      return;
    }
    data.changeClassifier(cmd.node, cmd.newClassifier);
    sendEventToSubscribers(
        partitionsOf(data, cmd.node),
        seqNum ->
            new ClassifierChanged(seqNum, cmd.node, cmd.newClassifier, oldClassifier)
                .addSource(source));
  }

  //
  // Children
  //

  private void handleAddChild(AddChild cmd, RepositoryData data, CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    requireInsertionIndex(
        parent.getContainmentValues(cmd.containment),
        cmd.index,
        cmd.parent,
        cmd.containment,
        "index");
    RepositoryData.NewTree newChild =
        data.validateNewTree(cmd.parent, newTree(cmd.newChild, cmd.parent));
    // The command is valid: from here on nothing can fail
    newChild.apply();
    data.insertContained(cmd.parent, cmd.containment, cmd.index, newChild.getRootId());
    SerializationChunk chunk = eventChunk(cmd.newChild);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ChildAdded(seqNum, cmd.parent, chunk, cmd.containment, cmd.index)
                .addSource(source));
  }

  private void handleDeleteChild(DeleteChild cmd, RepositoryData data, CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance deletedChild =
        requireExistingNode(data, cmd.deletedChild, "deletedChild");
    List<String> children =
        requireContainment(parent, cmd.containment, "containment").getChildrenIds();
    requireParentOf(parent, deletedChild, "parent", "deletedChild");
    requireIndex(children, cmd.index, cmd.parent, cmd.containment, "index");
    requireChildAt(children, cmd.index, cmd.deletedChild, cmd.parent, "index");
    List<String> descendants = new ArrayList<>();
    collectDescendants(data, cmd.deletedChild, descendants, null);
    Set<String> partitionIds = partitionsOf(data, cmd.parent);

    data.removeContained(cmd.parent, cmd.containment, cmd.index);
    data.deleteContainedTree(cmd.deletedChild);
    sendEventToSubscribers(
        partitionIds,
        seqNum ->
            new ChildDeleted(
                    seqNum, cmd.parent, cmd.deletedChild, descendants, cmd.index, cmd.containment)
                .addSource(source));
  }

  private void handleReplaceChild(
      @NotNull ReplaceChild cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance replacedChild =
        requireExistingNode(data, cmd.replacedChild, "replacedChild");
    List<String> children =
        requireContainment(parent, cmd.containment, "containment").getChildrenIds();
    requireParentOf(parent, replacedChild, "parent", "replacedChild");
    requireIndex(children, cmd.index, cmd.parent, cmd.containment, "index");
    requireChildAt(children, cmd.index, cmd.replacedChild, cmd.parent, "index");
    RepositoryData.NewTree newChild =
        data.validateNewTree(cmd.parent, newTree(cmd.newChild, cmd.parent));
    List<String> replacedDescendants = new ArrayList<>();
    collectDescendants(data, cmd.replacedChild, replacedDescendants, null);

    data.setContained(cmd.parent, cmd.containment, cmd.index, newChild.getRootId(), -1);
    data.deleteContainedTree(cmd.replacedChild);
    newChild.apply();
    SerializationChunk chunk = eventChunk(cmd.newChild);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ChildReplaced(
                    seqNum,
                    cmd.parent,
                    chunk,
                    cmd.replacedChild,
                    replacedDescendants,
                    cmd.containment,
                    cmd.index)
                .addSource(source));
  }

  private void handleMoveChildInSameContainmentInSameParent(
      @NotNull MoveChildInSameContainmentInSameParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance movedChild =
        requireExistingNode(data, cmd.movedChild, "movedChild");
    List<String> children =
        requireContainment(parent, cmd.containment, "containment").getChildrenIds();
    requireParentOf(parent, movedChild, "parent", "movedChild");
    requireIndex(children, cmd.oldIndex, cmd.parent, cmd.containment, "oldIndex");
    int newIndex =
        requireIndexOffset(children, cmd.oldIndex, cmd.indexOffset, cmd.parent, cmd.containment);
    requireChildAt(children, cmd.oldIndex, cmd.movedChild, cmd.parent, "oldIndex");

    data.moveContained(cmd.parent, cmd.containment, cmd.oldIndex, newIndex);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ChildMovedInSameContainmentInSameParent(
                    seqNum,
                    cmd.indexOffset,
                    cmd.movedChild,
                    cmd.parent,
                    cmd.containment,
                    cmd.oldIndex)
                .addSource(source));
  }

  private void handleMoveChildFromOtherContainmentInSameParent(
      @NotNull MoveChildFromOtherContainmentInSameParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance movedChild =
        requireExistingNode(data, cmd.movedChild, "movedChild");
    List<String> oldChildren =
        requireContainment(parent, cmd.oldContainment, "oldContainment").getChildrenIds();
    requireParentOf(parent, movedChild, "parent", "movedChild");
    requireIndex(oldChildren, cmd.oldIndex, cmd.parent, cmd.oldContainment, "oldIndex");
    requireChildAt(oldChildren, cmd.oldIndex, cmd.movedChild, cmd.parent, "oldIndex");
    if (cmd.oldContainment.equals(cmd.newContainment)) {
      throw oldAndNewContainmentIdentical(cmd.oldContainment);
    }
    requireInsertionIndex(
        parent.getContainmentValues(cmd.newContainment),
        cmd.newIndex,
        cmd.parent,
        cmd.newContainment,
        "newIndex");

    data.removeContained(cmd.parent, cmd.oldContainment, cmd.oldIndex);
    data.insertContained(cmd.parent, cmd.newContainment, cmd.newIndex, cmd.movedChild);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum -> {
          ChildMovedFromOtherContainmentInSameParent event =
              new ChildMovedFromOtherContainmentInSameParent(
                  seqNum, cmd.newContainment, cmd.newIndex, cmd.movedChild);
          event.parent = cmd.parent;
          event.oldContainment = cmd.oldContainment;
          event.oldIndex = cmd.oldIndex;
          return event.addSource(source);
        });
  }

  private void handleMoveChildFromContainmentInOtherParent(
      @NotNull MoveChildFromContainmentInOtherParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance oldParent = requireExistingNode(data, cmd.oldParent, "oldParent");
    SerializedClassifierInstance newParent = requireExistingNode(data, cmd.newParent, "newParent");
    SerializedClassifierInstance child = requireExistingNode(data, cmd.movedChild, "movedChild");
    requireParentOf(oldParent, child, "oldParent", "movedChild");
    List<String> oldChildren =
        requireContainment(oldParent, cmd.oldContainment, "oldContainment").getChildrenIds();
    requireIndex(oldChildren, cmd.oldIndex, cmd.oldParent, cmd.oldContainment, "oldIndex");
    requireChildAt(oldChildren, cmd.oldIndex, cmd.movedChild, cmd.oldParent, "oldIndex");
    if (cmd.oldParent.equals(cmd.newParent)) {
      throw oldAndNewParentIdentical(cmd.oldParent);
    }
    requireInsertionIndex(
        newParent.getContainmentValues(cmd.newContainment),
        cmd.newIndex,
        cmd.newParent,
        cmd.newContainment,
        "newIndex");
    requireNotInSubtree(data, cmd.newParent, cmd.movedChild);
    Set<String> partitionIds = partitionsOf(data, cmd.oldParent, cmd.newParent);

    data.removeContained(cmd.oldParent, cmd.oldContainment, cmd.oldIndex);
    data.insertContained(cmd.newParent, cmd.newContainment, cmd.newIndex, cmd.movedChild);
    data.setParent(cmd.movedChild, cmd.newParent);
    sendEventToSubscribers(
        partitionIds,
        seqNum -> {
          ChildMovedFromContainmentInOtherParent event =
              new ChildMovedFromContainmentInOtherParent(
                  seqNum, cmd.newParent, cmd.newContainment, cmd.newIndex, cmd.movedChild);
          event.oldParent = cmd.oldParent;
          event.oldContainment = cmd.oldContainment;
          event.oldIndex = cmd.oldIndex;
          return event.addSource(source);
        });
  }

  /**
   * Moves movedChild from oldContainment of oldParent to newContainment of newParent, replacing
   * replacedChild, which is deleted together with its descendants.
   */
  private void handleMoveAndReplaceChildFromContainmentInOtherParent(
      @NotNull MoveAndReplaceChildFromContainmentInOtherParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance newParent = requireExistingNode(data, cmd.newParent, "newParent");
    SerializedClassifierInstance oldParent = requireExistingNode(data, cmd.oldParent, "oldParent");
    SerializedClassifierInstance movedChild =
        requireExistingNode(data, cmd.movedChild, "movedChild");
    SerializedClassifierInstance replacedChild =
        requireExistingNode(data, cmd.replacedChild, "replacedChild");
    SerializedContainmentValue oldContainment =
        requireContainment(oldParent, cmd.oldContainment, "oldContainment");
    SerializedContainmentValue newContainment =
        requireContainment(newParent, cmd.newContainment, "newContainment");
    requireParentOf(oldParent, movedChild, "oldParent", "movedChild");
    requireParentOf(newParent, replacedChild, "newParent", "replacedChild");
    List<String> oldChildren = oldContainment.getChildrenIds();
    List<String> newChildren = newContainment.getChildrenIds();
    requireIndex(oldChildren, cmd.oldIndex, cmd.oldParent, cmd.oldContainment, "oldIndex");
    requireIndex(newChildren, cmd.newIndex, cmd.newParent, cmd.newContainment, "newIndex");
    requireChildAt(oldChildren, cmd.oldIndex, cmd.movedChild, cmd.oldParent, "oldIndex");
    requireChildAt(newChildren, cmd.newIndex, cmd.replacedChild, cmd.newParent, "newIndex");
    // Identical containments or indices are an error only when the parents are identical as well,
    // which is reported as such
    if (cmd.oldParent.equals(cmd.newParent)) {
      throw oldAndNewParentIdentical(cmd.oldParent);
    }
    requireNotInSubtree(data, cmd.newParent, cmd.movedChild);
    Set<String> partitionIds = partitionsOf(data, cmd.oldParent, cmd.newParent);
    List<String> replacedDescendants = new ArrayList<>();
    collectDescendants(data, cmd.replacedChild, replacedDescendants, cmd.movedChild);

    // The moved node is first removed from its old parent, which may be among the deleted nodes
    data.removeContained(cmd.oldParent, cmd.oldContainment, cmd.oldIndex);
    data.setContained(cmd.newParent, cmd.newContainment, cmd.newIndex, cmd.movedChild, -1);
    data.setParent(cmd.movedChild, cmd.newParent);
    data.deleteContainedTree(cmd.replacedChild);
    sendEventToSubscribers(
        partitionIds,
        seqNum ->
            new ChildMovedAndReplacedFromContainmentInOtherParent(
                    seqNum,
                    cmd.newParent,
                    cmd.newContainment,
                    cmd.newIndex,
                    cmd.movedChild,
                    cmd.oldParent,
                    cmd.oldContainment,
                    cmd.oldIndex,
                    cmd.replacedChild,
                    replacedDescendants)
                .addSource(source));
  }

  /**
   * Moves movedChild from oldContainment to newContainment of the same parent, replacing
   * replacedChild, which is deleted together with its descendants.
   */
  private void handleMoveAndReplaceChildFromOtherContainmentInSameParent(
      @NotNull MoveAndReplaceChildFromOtherContainmentInSameParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance movedChild =
        requireExistingNode(data, cmd.movedChild, "movedChild");
    SerializedClassifierInstance replacedChild =
        requireExistingNode(data, cmd.replacedChild, "replacedChild");
    SerializedContainmentValue oldContainment =
        requireContainment(parent, cmd.oldContainment, "oldContainment");
    SerializedContainmentValue newContainment =
        requireContainment(parent, cmd.newContainment, "newContainment");
    requireParentOf(parent, movedChild, "parent", "movedChild");
    requireParentOf(parent, replacedChild, "parent", "replacedChild");
    List<String> oldChildren = oldContainment.getChildrenIds();
    List<String> newChildren = newContainment.getChildrenIds();
    requireIndex(oldChildren, cmd.oldIndex, cmd.parent, cmd.oldContainment, "oldIndex");
    requireIndex(newChildren, cmd.newIndex, cmd.parent, cmd.newContainment, "newIndex");
    requireChildAt(oldChildren, cmd.oldIndex, cmd.movedChild, cmd.parent, "oldIndex");
    requireChildAt(newChildren, cmd.newIndex, cmd.replacedChild, cmd.parent, "newIndex");
    // Identical indices are an error only when the containments are identical as well, which is
    // reported as such
    if (cmd.oldContainment.equals(cmd.newContainment)) {
      throw oldAndNewContainmentIdentical(cmd.oldContainment);
    }
    List<String> replacedDescendants = new ArrayList<>();
    collectDescendants(data, cmd.replacedChild, replacedDescendants, null);

    data.setContained(cmd.parent, cmd.newContainment, cmd.newIndex, cmd.movedChild, -1);
    data.removeContained(cmd.parent, cmd.oldContainment, cmd.oldIndex);
    data.deleteContainedTree(cmd.replacedChild);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ChildMovedAndReplacedFromOtherContainmentInSameParent(
                    seqNum,
                    cmd.newContainment,
                    cmd.newIndex,
                    cmd.movedChild,
                    cmd.parent,
                    cmd.oldContainment,
                    cmd.oldIndex,
                    cmd.replacedChild,
                    replacedDescendants)
                .addSource(source));
  }

  /**
   * Moves movedChild from oldIndex by indexOffset positions within the same containment, replacing
   * replacedChild, which is deleted together with its descendants.
   */
  private void handleMoveAndReplaceChildInSameContainmentInSameParent(
      @NotNull MoveAndReplaceChildInSameContainmentInSameParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance movedChild =
        requireExistingNode(data, cmd.movedChild, "movedChild");
    SerializedClassifierInstance replacedChild =
        requireExistingNode(data, cmd.replacedChild, "replacedChild");
    SerializedContainmentValue containment =
        requireContainment(parent, cmd.containment, "containment");
    requireParentOf(parent, movedChild, "parent", "movedChild");
    requireParentOf(parent, replacedChild, "parent", "replacedChild");
    List<String> children = containment.getChildrenIds();
    requireIndex(children, cmd.oldIndex, cmd.parent, cmd.containment, "oldIndex");
    int targetIndex =
        requireIndexOffset(children, cmd.oldIndex, cmd.indexOffset, cmd.parent, cmd.containment);
    requireChildAt(children, cmd.oldIndex, cmd.movedChild, cmd.parent, "oldIndex");
    requireChildAt(children, targetIndex, cmd.replacedChild, cmd.parent, "indexOffset");
    List<String> replacedDescendants = new ArrayList<>();
    collectDescendants(data, cmd.replacedChild, replacedDescendants, null);

    // As described in the specification: first, the element at the target index is overwritten
    // with the moved element; then, the element at oldIndex is removed. Hence, the moved element
    // ends up at index (targetIndex - 1) when moving up and at index targetIndex when moving down
    data.setContained(cmd.parent, cmd.containment, targetIndex, cmd.movedChild, cmd.oldIndex);
    data.deleteContainedTree(cmd.replacedChild);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new ChildMovedAndReplacedInSameContainmentInSameParent(
                    seqNum,
                    cmd.indexOffset,
                    cmd.movedChild,
                    cmd.parent,
                    cmd.containment,
                    cmd.oldIndex,
                    cmd.replacedChild,
                    replacedDescendants)
                .addSource(source));
  }

  //
  // Annotations
  //

  private void handleAddAnnotation(
      @NotNull AddAnnotation cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    requireInsertionIndex(parent.getAnnotations(), cmd.index, cmd.parent, null, "index");
    RepositoryData.NewTree newAnnotation =
        data.validateNewTree(cmd.parent, newTree(cmd.newAnnotation, cmd.parent));

    newAnnotation.apply();
    data.insertContained(cmd.parent, null, cmd.index, newAnnotation.getRootId());
    SerializationChunk chunk = eventChunk(cmd.newAnnotation);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum -> new AnnotationAdded(seqNum, cmd.parent, chunk, cmd.index).addSource(source));
  }

  private void handleDeleteAnnotation(
      @NotNull DeleteAnnotation cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance deletedAnnotation =
        requireExistingNode(data, cmd.deletedAnnotation, "deletedAnnotation");
    requireParentOf(parent, deletedAnnotation, "parent", "deletedAnnotation");
    List<String> annotations = parent.getAnnotations();
    requireIndex(annotations, cmd.index, cmd.parent, null, "index");
    requireAnnotationAt(annotations, cmd.index, cmd.deletedAnnotation, cmd.parent, "index");
    List<String> descendants = new ArrayList<>();
    collectDescendants(data, cmd.deletedAnnotation, descendants, null);
    Set<String> partitionIds = partitionsOf(data, cmd.parent);

    data.removeContained(cmd.parent, null, cmd.index);
    data.deleteContainedTree(cmd.deletedAnnotation);
    sendEventToSubscribers(
        partitionIds,
        seqNum ->
            new AnnotationDeleted(
                    seqNum,
                    cmd.deletedAnnotation,
                    descendants.toArray(new String[0]),
                    cmd.parent,
                    cmd.index)
                .addSource(source));
  }

  private void handleReplaceAnnotation(
      @NotNull ReplaceAnnotation cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance replacedAnnotation =
        requireExistingNode(data, cmd.replacedAnnotation, "replacedAnnotation");
    requireParentOf(parent, replacedAnnotation, "parent", "replacedAnnotation");
    List<String> annotations = parent.getAnnotations();
    requireIndex(annotations, cmd.index, cmd.parent, null, "index");
    requireAnnotationAt(annotations, cmd.index, cmd.replacedAnnotation, cmd.parent, "index");
    RepositoryData.NewTree newAnnotation =
        data.validateNewTree(cmd.parent, newTree(cmd.newAnnotation, cmd.parent));
    List<String> descendants = new ArrayList<>();
    collectDescendants(data, cmd.replacedAnnotation, descendants, null);

    data.setContained(cmd.parent, null, cmd.index, newAnnotation.getRootId(), -1);
    data.deleteContainedTree(cmd.replacedAnnotation);
    newAnnotation.apply();
    SerializationChunk chunk = eventChunk(cmd.newAnnotation);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new AnnotationReplaced(
                    seqNum,
                    chunk,
                    cmd.replacedAnnotation,
                    descendants.toArray(new String[0]),
                    cmd.parent,
                    cmd.index)
                .addSource(source));
  }

  private void handleMoveAnnotationInSameParent(
      @NotNull MoveAnnotationInSameParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance movedAnnotation =
        requireExistingNode(data, cmd.movedAnnotation, "movedAnnotation");
    requireParentOf(parent, movedAnnotation, "parent", "movedAnnotation");
    List<String> annotations = parent.getAnnotations();
    requireIndex(annotations, cmd.oldIndex, cmd.parent, null, "oldIndex");
    int newIndex = requireIndexOffset(annotations, cmd.oldIndex, cmd.indexOffset, cmd.parent, null);
    requireAnnotationAt(annotations, cmd.oldIndex, cmd.movedAnnotation, cmd.parent, "oldIndex");

    data.moveContained(cmd.parent, null, cmd.oldIndex, newIndex);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new AnnotationMovedInSameParent(
                    seqNum, cmd.indexOffset, cmd.movedAnnotation, cmd.parent, cmd.oldIndex)
                .addSource(source));
  }

  private void handleMoveAnnotationFromOtherParent(
      @NotNull MoveAnnotationFromOtherParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance oldParent = requireExistingNode(data, cmd.oldParent, "oldParent");
    SerializedClassifierInstance newParent = requireExistingNode(data, cmd.newParent, "newParent");
    SerializedClassifierInstance annotation =
        requireExistingNode(data, cmd.movedAnnotation, "movedAnnotation");
    requireParentOf(oldParent, annotation, "oldParent", "movedAnnotation");
    List<String> oldAnnotations = oldParent.getAnnotations();
    requireIndex(oldAnnotations, cmd.oldIndex, cmd.oldParent, null, "oldIndex");
    requireAnnotationAt(
        oldAnnotations, cmd.oldIndex, cmd.movedAnnotation, cmd.oldParent, "oldIndex");
    if (cmd.oldParent.equals(cmd.newParent)) {
      throw oldAndNewParentIdentical(cmd.oldParent);
    }
    requireInsertionIndex(
        newParent.getAnnotations(), cmd.newIndex, cmd.newParent, null, "newIndex");
    requireNotInSubtree(data, cmd.newParent, cmd.movedAnnotation);
    Set<String> partitionIds = partitionsOf(data, cmd.oldParent, cmd.newParent);

    data.removeContained(cmd.oldParent, null, cmd.oldIndex);
    data.insertContained(cmd.newParent, null, cmd.newIndex, cmd.movedAnnotation);
    data.setParent(cmd.movedAnnotation, cmd.newParent);
    sendEventToSubscribers(
        partitionIds,
        seqNum ->
            new AnnotationMovedFromOtherParent(
                    seqNum,
                    cmd.newParent,
                    cmd.newIndex,
                    cmd.movedAnnotation,
                    cmd.oldParent,
                    cmd.oldIndex)
                .addSource(source));
  }

  /**
   * Moves movedAnnotation from the annotations of oldParent to the annotations of newParent,
   * replacing replacedAnnotation, which is deleted together with its descendants.
   */
  private void handleMoveAndReplaceAnnotationFromOtherParent(
      @NotNull MoveAndReplaceAnnotationFromOtherParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance newParent = requireExistingNode(data, cmd.newParent, "newParent");
    SerializedClassifierInstance oldParent = requireExistingNode(data, cmd.oldParent, "oldParent");
    SerializedClassifierInstance movedAnnotation =
        requireExistingNode(data, cmd.movedAnnotation, "movedAnnotation");
    SerializedClassifierInstance replacedAnnotation =
        requireExistingNode(data, cmd.replacedAnnotation, "replacedAnnotation");
    requireParentOf(oldParent, movedAnnotation, "oldParent", "movedAnnotation");
    requireParentOf(newParent, replacedAnnotation, "newParent", "replacedAnnotation");
    List<String> oldAnnotations = oldParent.getAnnotations();
    List<String> newAnnotations = newParent.getAnnotations();
    requireIndex(oldAnnotations, cmd.oldIndex, cmd.oldParent, null, "oldIndex");
    requireIndex(newAnnotations, cmd.newIndex, cmd.newParent, null, "newIndex");
    requireAnnotationAt(
        oldAnnotations, cmd.oldIndex, cmd.movedAnnotation, cmd.oldParent, "oldIndex");
    requireAnnotationAt(
        newAnnotations, cmd.newIndex, cmd.replacedAnnotation, cmd.newParent, "newIndex");
    // Identical indices are an error only when the parents are identical as well, which is
    // reported as such
    if (cmd.oldParent.equals(cmd.newParent)) {
      throw oldAndNewParentIdentical(cmd.oldParent);
    }
    requireNotInSubtree(data, cmd.newParent, cmd.movedAnnotation);
    Set<String> partitionIds = partitionsOf(data, cmd.oldParent, cmd.newParent);
    List<String> replacedDescendants = new ArrayList<>();
    collectDescendants(data, cmd.replacedAnnotation, replacedDescendants, cmd.movedAnnotation);

    // The moved node is first removed from its old parent, which may be among the deleted nodes
    data.removeContained(cmd.oldParent, null, cmd.oldIndex);
    data.setContained(cmd.newParent, null, cmd.newIndex, cmd.movedAnnotation, -1);
    data.setParent(cmd.movedAnnotation, cmd.newParent);
    data.deleteContainedTree(cmd.replacedAnnotation);
    sendEventToSubscribers(
        partitionIds,
        seqNum ->
            new AnnotationMovedAndReplacedFromOtherParent(
                    seqNum,
                    cmd.newParent,
                    cmd.newIndex,
                    cmd.movedAnnotation,
                    cmd.oldParent,
                    cmd.oldIndex,
                    cmd.replacedAnnotation,
                    replacedDescendants.toArray(new String[0]))
                .addSource(source));
  }

  /**
   * Moves movedAnnotation from oldIndex by indexOffset positions within the annotations of the same
   * parent, replacing replacedAnnotation, which is deleted together with its descendants.
   */
  private void handleMoveAndReplaceAnnotationInSameParent(
      @NotNull MoveAndReplaceAnnotationInSameParent cmd,
      @NotNull RepositoryData data,
      @NotNull CommandSource source) {
    SerializedClassifierInstance parent = requireExistingNode(data, cmd.parent, "parent");
    SerializedClassifierInstance movedAnnotation =
        requireExistingNode(data, cmd.movedAnnotation, "movedAnnotation");
    SerializedClassifierInstance replacedAnnotation =
        requireExistingNode(data, cmd.replacedAnnotation, "replacedAnnotation");
    requireParentOf(parent, movedAnnotation, "parent", "movedAnnotation");
    requireParentOf(parent, replacedAnnotation, "parent", "replacedAnnotation");
    List<String> annotations = parent.getAnnotations();
    requireIndex(annotations, cmd.oldIndex, cmd.parent, null, "oldIndex");
    int targetIndex =
        requireIndexOffset(annotations, cmd.oldIndex, cmd.indexOffset, cmd.parent, null);
    requireAnnotationAt(annotations, cmd.oldIndex, cmd.movedAnnotation, cmd.parent, "oldIndex");
    requireAnnotationAt(
        annotations, targetIndex, cmd.replacedAnnotation, cmd.parent, "indexOffset");
    List<String> replacedDescendants = new ArrayList<>();
    collectDescendants(data, cmd.replacedAnnotation, replacedDescendants, null);

    // As described in the specification: first, the element at the target index is overwritten
    // with the moved element; then, the element at oldIndex is removed. Hence, the moved element
    // ends up at index (targetIndex - 1) when moving up and at index targetIndex when moving down
    data.setContained(cmd.parent, null, targetIndex, cmd.movedAnnotation, cmd.oldIndex);
    data.deleteContainedTree(cmd.replacedAnnotation);
    sendEventToSubscribers(
        partitionsOf(data, cmd.parent),
        seqNum ->
            new AnnotationMovedAndReplacedInSameParent(
                    seqNum,
                    cmd.indexOffset,
                    cmd.movedAnnotation,
                    cmd.parent,
                    cmd.oldIndex,
                    cmd.replacedAnnotation,
                    replacedDescendants.toArray(new String[0]))
                .addSource(source));
  }

  //
  // Partitions
  //

  private void handleAddPartition(
      @NotNull AddPartition cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    data.createPartitionsTransactional(cmd.newPartition.getClassifierInstances());
    // The participation creating a partition is automatically subscribed to it
    List<String> newPartitionIds =
        cmd.newPartition.getClassifierInstances().stream()
            .filter(n -> n.getParentNodeID() == null)
            .map(SerializedClassifierInstance::getID)
            .collect(Collectors.toList());
    SerializationChunk newPartition = eventChunk(cmd.newPartition);
    List<AdditionalInfo> infos = distributedInfos;
    ParticipationManager.PartitionAddedProducer producer =
        (seqNum, depthLimit) -> {
          PartitionAdded event =
              new PartitionAdded(
                      seqNum,
                      depthLimit == Integer.MAX_VALUE
                          ? newPartition
                          : limitDepth(newPartition, depthLimit))
                  .addSource(source);
          if (infos != null) {
            event.additionalInfos.addAll(infos);
          }
          return event;
        };
    if (composite != null) {
      composite.addPartitionAdded(sender, newPartitionIds, producer);
    } else {
      participationManager.sendPartitionAdded(sender, newPartitionIds, producer);
    }
  }

  /**
   * The chunk to put in an event about the given new nodes, which are now stored. Within a
   * composite command, events are sent only once all the parts have been applied, and the following
   * parts may change the stored nodes: the event then gets a copy of the nodes as they are now.
   */
  private @NotNull SerializationChunk eventChunk(@NotNull SerializationChunk chunk) {
    if (composite == null) {
      return chunk;
    }
    SerializationChunk copy = new SerializationChunk();
    copy.setSerializationFormatVersion(chunk.getSerializationFormatVersion());
    for (SerializedClassifierInstance node : chunk.getClassifierInstances()) {
      copy.addClassifierInstance(RepositoryData.copyOf(node));
    }
    return copy;
  }

  /**
   * The nodes of the chunk up to the given depth from its roots (the nodes whose parent is not in
   * the chunk), in the order of the chunk. Nodes are shared with the given chunk.
   */
  static @NotNull SerializationChunk limitDepth(@NotNull SerializationChunk chunk, int depthLimit) {
    List<SerializedClassifierInstance> nodes = chunk.getClassifierInstances();
    Map<String, SerializedClassifierInstance> byId = new HashMap<>(nodes.size() * 2);
    for (SerializedClassifierInstance node : nodes) {
      byId.put(node.getID(), node);
    }
    Map<String, Integer> depths = new HashMap<>(nodes.size() * 2);
    Deque<SerializedClassifierInstance> queue = new ArrayDeque<>();
    for (SerializedClassifierInstance node : nodes) {
      if (node.getParentNodeID() == null || !byId.containsKey(node.getParentNodeID())) {
        depths.put(node.getID(), 0);
        queue.add(node);
      }
    }
    while (!queue.isEmpty()) {
      SerializedClassifierInstance node = queue.poll();
      int depth = depths.get(node.getID());
      if (depth >= depthLimit) {
        continue;
      }
      List<String> contained = new ArrayList<>(node.getChildren());
      contained.addAll(node.getAnnotations());
      for (String id : contained) {
        SerializedClassifierInstance child = byId.get(id);
        if (child != null && !depths.containsKey(id)) {
          depths.put(id, depth + 1);
          queue.add(child);
        }
      }
    }
    SerializationChunk result = new SerializationChunk();
    result.setSerializationFormatVersion(chunk.getSerializationFormatVersion());
    for (SerializedClassifierInstance node : nodes) {
      if (depths.containsKey(node.getID())) {
        result.addClassifierInstance(node);
      }
    }
    return result;
  }

  private void handleDeletePartition(
      @NotNull DeletePartition cmd, @NotNull RepositoryData data, @NotNull CommandSource source) {
    if (!data.nodesByID.containsKey(cmd.deletedPartition)
        || !data.partitionIDs.contains(cmd.deletedPartition)) {
      throw new InvalidCommandException(
          StandardErrorCode.UNKNOWN_NODE,
          "Unknown partition " + cmd.deletedPartition,
          "node",
          cmd.deletedPartition,
          "parameter",
          "deletedPartition");
    }
    List<String> descendants = new ArrayList<>();
    collectDescendants(data, cmd.deletedPartition, descendants, null);
    data.deletePartitionsTransactional(List.of(cmd.deletedPartition));
    IntFunction<DeltaEvent> producer =
        withInfos(
            seqNum ->
                new PartitionDeleted(seqNum, cmd.deletedPartition, descendants).addSource(source));
    // As per the specification of PartitionDeleted, clients are then unsubscribed from the deleted
    // partition: if a partition with the same ID is created later, they need to subscribe again
    if (composite != null) {
      composite.addPartitionDeleted(sender, cmd.deletedPartition, producer);
    } else {
      participationManager.sendPartitionDeleted(sender, cmd.deletedPartition, producer);
    }
  }

  //
  // Events
  //

  /**
   * Sends the event to the participation which sent the command, and to the participations
   * subscribed to the contents of any of the given partitions. Within a composite command the event
   * is collected, to be sent as part of the composite event.
   */
  private void sendEventToSubscribers(
      @NotNull Collection<String> partitionIds, @NotNull IntFunction<DeltaEvent> producer) {
    IntFunction<DeltaEvent> eventProducer = withInfos(producer);
    if (composite != null) {
      composite.addToSubscribers(sender, partitionIds, eventProducer);
    } else {
      participationManager.sendToSubscribers(sender, partitionIds, eventProducer);
    }
  }

  /** Returns the IDs of the partitions containing the given nodes. */
  private @NotNull Set<String> partitionsOf(
      @NotNull RepositoryData data, @NotNull String... nodeIds) {
    Set<String> partitionIds = new LinkedHashSet<>();
    for (String nodeId : nodeIds) {
      SerializedClassifierInstance node = data.nodesByID.get(nodeId);
      while (node != null && node.getParentNodeID() != null) {
        node = data.nodesByID.get(node.getParentNodeID());
      }
      if (node != null) {
        partitionIds.add(node.getID());
      }
    }
    return partitionIds;
  }

  //
  // Applying changes
  //

  /**
   * Collects the IDs of all the descendants of the given node, children and annotations.
   *
   * @param excluded a node which is not collected, together with its descendants, or null
   */
  private static void collectDescendants(
      @NotNull RepositoryData data,
      @NotNull String nodeId,
      @NotNull List<String> descendants,
      @Nullable String excluded) {
    SerializedClassifierInstance node = data.nodesByID.get(nodeId);
    if (node == null) return;
    List<String> directDescendants = new ArrayList<>(node.getChildren());
    directDescendants.addAll(node.getAnnotations());
    for (String descendantId : directDescendants) {
      if (descendantId.equals(excluded)) {
        continue;
      }
      descendants.add(descendantId);
      collectDescendants(data, descendantId, descendants, excluded);
    }
  }

  //
  // Validation
  //

  /**
   * The nodes of a new tree sent by a command. The root, the only node not contained in another
   * node of the chunk, is placed under the parent given by the command: whatever parent it has in
   * the chunk is ignored. Whether the nodes are really a new tree is checked by {@link
   * RepositoryData#validateNewTree}.
   *
   * @throws InvalidCommandException if the chunk does not have exactly one root
   */
  private static @NotNull List<SerializedClassifierInstance> newTree(
      @NotNull SerializationChunk chunk, @NotNull String parent) {
    List<SerializedClassifierInstance> nodes = chunk.getClassifierInstances();
    Set<String> contained = new HashSet<>();
    for (SerializedClassifierInstance node : nodes) {
      for (SerializedContainmentValue containment : node.getContainments()) {
        contained.addAll(containment.getChildrenIds());
      }
      contained.addAll(node.getAnnotations());
    }
    List<SerializedClassifierInstance> roots =
        nodes.stream().filter(n -> !contained.contains(n.getID())).collect(Collectors.toList());
    if (roots.size() != 1) {
      if (roots.isEmpty() && !nodes.isEmpty()) {
        // Each node is contained in another one
        throw new InvalidCommandException(
            StandardErrorCode.CIRCULAR_CONTAINMENT,
            "The nodes of the chunk all contain each other: there is a containment cycle");
      }
      throw new InvalidCommandException(
          StandardErrorCode.INVALID_ANCHOR_NODE,
          "The chunk should contain exactly one tree, but it has "
              + roots.size()
              + " roots: "
              + roots.stream()
                  .map(SerializedClassifierInstance::getID)
                  .collect(Collectors.toList()));
    }
    roots.get(0).setParentNodeID(parent);
    return nodes;
  }

  /** Returns the node or throws an {@link InvalidCommandException} with code unknownNode. */
  private static @NotNull SerializedClassifierInstance requireExistingNode(
      @NotNull RepositoryData data, @NotNull String nodeId, @NotNull String parameter) {
    SerializedClassifierInstance node = data.nodesByID.get(nodeId);
    if (node == null) {
      throw new InvalidCommandException(
          StandardErrorCode.UNKNOWN_NODE,
          "Unknown node " + nodeId + " (parameter " + parameter + ")",
          "node",
          nodeId,
          "parameter",
          parameter);
    }
    return node;
  }

  /**
   * Returns the value of the given containment in the parent, or throws an {@link
   * InvalidCommandException} with code unknownContainment if the parent has no such containment.
   */
  private static @NotNull SerializedContainmentValue requireContainment(
      @NotNull SerializedClassifierInstance parent,
      @NotNull MetaPointer containment,
      @NotNull String parameter) {
    for (SerializedContainmentValue value : parent.getContainments()) {
      if (containment.equals(value.getMetaPointer())) {
        return value;
      }
    }
    throw new InvalidCommandException(
        StandardErrorCode.UNKNOWN_CONTAINMENT,
        "Node "
            + parent.getID()
            + " has no containment "
            + containment
            + " (parameter "
            + parameter
            + ")",
        "parent",
        parent.getID(),
        "containment",
        serialized(containment));
  }

  /**
   * Returns the current value of the property, or throws an {@link InvalidCommandException} with
   * code propertyNotSet if it is not set.
   */
  private static @NotNull String requirePropertySet(
      @NotNull SerializedClassifierInstance node, @NotNull MetaPointer property) {
    String value = node.getPropertyValue(property);
    if (value == null) {
      throw new InvalidCommandException(
          StandardErrorCode.PROPERTY_NOT_SET,
          "Property " + property + " of node " + node.getID() + " is not set",
          "parent",
          node.getID(),
          "property",
          serialized(property));
    }
    return value;
  }

  /**
   * Throws an {@link InvalidCommandException} with code referenceNotSet if the reference has no
   * entries.
   */
  private static void requireReferenceSet(
      @NotNull List<SerializedReferenceValue.Entry> entries,
      @NotNull String parent,
      @NotNull MetaPointer reference) {
    if (entries.isEmpty()) {
      throw new InvalidCommandException(
          StandardErrorCode.REFERENCE_NOT_SET,
          "Reference " + reference + " of node " + parent + " is not set",
          "parent",
          parent,
          "reference",
          serialized(reference));
    }
  }

  /**
   * Throws an {@link InvalidCommandException} with code undefinedReferenceTarget if both the target
   * and the resolve info are null.
   */
  private static void requireReferenceTarget(
      @Nullable String target,
      @Nullable String resolveInfo,
      @NotNull String parent,
      @NotNull MetaPointer reference,
      @NotNull String parameter) {
    if (target == null && resolveInfo == null) {
      throw new InvalidCommandException(
          StandardErrorCode.UNDEFINED_REFERENCE_TARGET,
          "Neither the target nor the resolve info are given for reference "
              + reference
              + " of node "
              + parent,
          "parent",
          parent,
          "reference",
          serialized(reference),
          "parameter",
          parameter);
    }
  }

  /**
   * Throws an {@link InvalidCommandException} with code indexReferenceMismatch if the entry at the
   * given index of the reference does not have the expected target and resolve info (those which
   * are given: null means not given).
   */
  private static void requireReferenceAt(
      @NotNull SerializedReferenceValue.Entry actual,
      @Nullable String target,
      @Nullable String resolveInfo,
      @NotNull String parent,
      @NotNull MetaPointer reference,
      int index) {
    // Only what is given is compared: a client may know only the target, or only the resolve info
    if ((target != null && !target.equals(actual.getReference()))
        || (resolveInfo != null && !resolveInfo.equals(actual.getResolveInfo()))) {
      throw new InvalidCommandException(
          StandardErrorCode.INDEX_REFERENCE_MISMATCH,
          "Entry at index "
              + index
              + " of reference "
              + reference
              + " of node "
              + parent
              + " is "
              + actual
              + ", not (target "
              + target
              + ", resolveInfo "
              + resolveInfo
              + ")",
          "parent",
          parent,
          "reference",
          serialized(reference),
          "index",
          Integer.toString(index),
          "target",
          target,
          "resolveInfo",
          resolveInfo,
          "actualTarget",
          actual.getReference(),
          "actualResolveInfo",
          actual.getResolveInfo(),
          "parameter",
          "index");
    }
  }

  /**
   * Throws an {@link InvalidCommandException} with code parentMismatch if child is not a child (or
   * annotation) of parent.
   */
  private static void requireParentOf(
      @NotNull SerializedClassifierInstance parent,
      @NotNull SerializedClassifierInstance child,
      @NotNull String parentParameter,
      @NotNull String childParameter) {
    if (!parent.getID().equals(child.getParentNodeID())) {
      throw new InvalidCommandException(
          StandardErrorCode.PARENT_MISMATCH,
          "Node "
              + parent.getID()
              + " ("
              + parentParameter
              + ") is not the parent of node "
              + child.getID()
              + " ("
              + childParameter
              + "), whose parent is "
              + child.getParentNodeID(),
          "parent",
          parent.getID(),
          "child",
          child.getID(),
          "actualParent",
          child.getParentNodeID(),
          "parentParameter",
          parentParameter,
          "childParameter",
          childParameter);
    }
  }

  /**
   * Throws an {@link InvalidCommandException} with code indexOutOfRange if the index is not a valid
   * index of the list.
   *
   * @param feature the feature holding the list, null for the annotations
   */
  private static void requireIndex(
      @NotNull List<?> list,
      int index,
      @NotNull String parent,
      @Nullable MetaPointer feature,
      @NotNull String parameter) {
    if (index < 0 || index >= list.size()) {
      throw indexOutOfRange(list, index, parent, feature, parameter, "");
    }
  }

  /**
   * Throws an {@link InvalidCommandException} with code indexOutOfRange if an element cannot be
   * inserted in the list at the given index.
   *
   * @param feature the feature holding the list, null for the annotations
   */
  private static void requireInsertionIndex(
      @NotNull List<?> list,
      int index,
      @NotNull String parent,
      @Nullable MetaPointer feature,
      @NotNull String parameter) {
    if (index < 0 || index > list.size()) {
      throw indexOutOfRange(list, index, parent, feature, parameter, "inserting into ");
    }
  }

  private static @NotNull InvalidCommandException indexOutOfRange(
      @NotNull List<?> list,
      int index,
      @NotNull String parent,
      @Nullable MetaPointer feature,
      @NotNull String parameter,
      @NotNull String action) {
    return new InvalidCommandException(
        StandardErrorCode.INDEX_OUT_OF_RANGE,
        "Index "
            + index
            + " ("
            + parameter
            + ") is out of range for "
            + action
            + describe(feature)
            + " of node "
            + parent
            + ", which has size "
            + list.size(),
        "parent",
        parent,
        "feature",
        feature == null ? null : serialized(feature),
        "size",
        Integer.toString(list.size()),
        "index",
        Integer.toString(index),
        "parameter",
        parameter);
  }

  private static @NotNull String describe(@Nullable MetaPointer feature) {
    return feature == null ? "the annotations" : "feature " + feature;
  }

  /**
   * Throws an {@link InvalidCommandException} with code invalidIndexOffset if the index offset is 0
   * or (oldIndex + indexOffset) is not a valid index of the list.
   *
   * @param feature the feature holding the list, null for the annotations
   * @return the target index (oldIndex + indexOffset)
   */
  private static int requireIndexOffset(
      @NotNull List<String> list,
      int oldIndex,
      int indexOffset,
      @NotNull String parent,
      @Nullable MetaPointer feature) {
    int targetIndex = oldIndex + indexOffset;
    if (indexOffset == 0 || targetIndex < 0 || targetIndex >= list.size()) {
      int min = -oldIndex;
      int max = list.size() - 1 - oldIndex;
      throw new InvalidCommandException(
          StandardErrorCode.INVALID_INDEX_OFFSET,
          "Index offset "
              + indexOffset
              + " is invalid for old index "
              + oldIndex
              + " in "
              + describe(feature)
              + " of node "
              + parent
              + ", of size "
              + list.size()
              + ": valid offsets are in ["
              + min
              + ".."
              + max
              + "] and different from 0",
          "parent",
          parent,
          "feature",
          feature == null ? null : serialized(feature),
          "offset",
          Integer.toString(indexOffset),
          "min",
          Integer.toString(min),
          "max",
          Integer.toString(max),
          "parameter",
          "indexOffset");
    }
    return targetIndex;
  }

  /**
   * Throws an {@link InvalidCommandException} with code indexChildMismatch if the child at the
   * given index is not the expected one.
   */
  private static void requireChildAt(
      @NotNull List<String> children,
      int index,
      @NotNull String expectedChild,
      @NotNull String parent,
      @NotNull String parameter) {
    String actual = children.get(index);
    if (!actual.equals(expectedChild)) {
      throw new InvalidCommandException(
          StandardErrorCode.INDEX_CHILD_MISMATCH,
          mismatchMessage("Child", index, parameter, parent, actual, expectedChild),
          "parent",
          parent,
          "index",
          Integer.toString(index),
          "child",
          expectedChild,
          "actual",
          actual,
          "parameter",
          parameter);
    }
  }

  /**
   * Throws an {@link InvalidCommandException} with code indexAnnotationMismatch if the annotation
   * at the given index is not the expected one.
   */
  private static void requireAnnotationAt(
      @NotNull List<String> annotations,
      int index,
      @NotNull String expectedAnnotation,
      @NotNull String parent,
      @NotNull String parameter) {
    String actual = annotations.get(index);
    if (!actual.equals(expectedAnnotation)) {
      throw new InvalidCommandException(
          StandardErrorCode.INDEX_ANNOTATION_MISMATCH,
          mismatchMessage("Annotation", index, parameter, parent, actual, expectedAnnotation),
          "parent",
          parent,
          "index",
          Integer.toString(index),
          "annotation",
          expectedAnnotation,
          "actual",
          actual,
          "parameter",
          parameter);
    }
  }

  private static @NotNull String mismatchMessage(
      @NotNull String elementDescription,
      int index,
      @NotNull String parameter,
      @NotNull String parent,
      @NotNull String actual,
      @NotNull String expected) {
    return elementDescription
        + " at index "
        + index
        + " ("
        + parameter
        + ") of node "
        + parent
        + " is "
        + actual
        + ", not "
        + expected;
  }

  /**
   * Throws an {@link InvalidCommandException} with code circularContainment if newParent is the
   * moved node or one of its descendants. It walks up the ancestors of newParent: it costs as much
   * as the depth of newParent, not as the size of the moved subtree.
   */
  // node and current come from the same map, so identity tells when the walk reaches node
  @SuppressWarnings("ReferenceEquality")
  private static void requireNotInSubtree(
      @NotNull RepositoryData data, @NotNull String newParent, @NotNull String movedNode) {
    SerializedClassifierInstance node = data.nodesByID.get(newParent);
    while (node != null) {
      if (node.getID().equals(movedNode)) {
        // Only now, on the error path, the cycle is described
        List<String> cycle = new ArrayList<>();
        SerializedClassifierInstance current = data.nodesByID.get(newParent);
        while (current != null) {
          cycle.add(0, current.getID());
          if (current == node) {
            break;
          }
          current = data.nodesByID.get(current.getParentNodeID());
        }
        String cycleIds = String.join(",", cycle);
        throw new InvalidCommandException(
            StandardErrorCode.CIRCULAR_CONTAINMENT,
            "Moving node "
                + movedNode
                + " under node "
                + newParent
                + " would create a containment cycle: "
                + cycleIds,
            "cycle",
            cycleIds);
      }
      String parentId = node.getParentNodeID();
      node = parentId == null ? null : data.nodesByID.get(parentId);
    }
  }

  private static @NotNull InvalidCommandException oldAndNewParentIdentical(@NotNull String parent) {
    return new InvalidCommandException(
        StandardErrorCode.OLD_AND_NEW_PARENT_IDENTICAL,
        "Old and new parent are both " + parent,
        "parent",
        parent);
  }

  private static @NotNull InvalidCommandException oldAndNewContainmentIdentical(
      @NotNull MetaPointer containment) {
    return new InvalidCommandException(
        StandardErrorCode.OLD_AND_NEW_CONTAINMENT_IDENTICAL,
        "Old and new containment are both " + containment,
        "containment",
        serialized(containment));
  }

  /**
   * A command which cannot be applied: it is answered with an error event having the given code,
   * sent only to the issuing participation. The state of the repository is left unchanged.
   */
  private static class InvalidCommandException extends RuntimeException {
    final @NotNull String errorCode;

    /**
     * The details of the error, as alternating keys and values (null values are omitted), or null.
     */
    final @Nullable String[] data;

    InvalidCommandException(
        @NotNull StandardErrorCode errorCode, @NotNull String message, @Nullable String... data) {
      this(errorCode.code, message, data);
    }

    InvalidCommandException(
        @NotNull String errorCode, @NotNull String message, @Nullable String... data) {
      // The stack trace is not needed: the exception only carries the error to report
      super(message, null, false, false);
      this.errorCode = errorCode;
      this.data = data;
    }
  }
}
