package io.lionweb.client.inmemory;

import io.lionweb.LionWebVersion;
import io.lionweb.client.delta.DeltaProtocolVersion;
import io.lionweb.client.delta.DeltaQueryReceiver;
import io.lionweb.client.delta.messages.DeltaQuery;
import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.client.delta.messages.events.CustomErrorCode;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.queries.*;
import io.lionweb.client.delta.messages.queries.participations.*;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsRequest;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.UnsubscribeFromPartitionContentsRequest;
import io.lionweb.client.delta.messages.queries.subscriptions.UnsubscribeFromPartitionContentsResponse;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Answers the queries received through one connection ({@link DeltaSession}). Participation queries
 * (SignOn, Reconnect and SignOff) bind and unbind the participation of the connection; the other
 * queries are executed on behalf of the participation bound to the connection.
 */
class DeltaQueryReceiverImpl implements DeltaQueryReceiver {

  private final @NotNull DeltaSession session;
  private final @NotNull InMemoryServer inMemoryServer;

  DeltaQueryReceiverImpl(@NotNull DeltaSession session, @NotNull InMemoryServer inMemoryServer) {
    this.session = session;
    this.inMemoryServer = inMemoryServer;
  }

  @NotNull
  @Override
  public DeltaQueryResponse receiveQuery(@NotNull DeltaQuery query) {
    if (query instanceof SignOnRequest) {
      return signOn((SignOnRequest) query);
    } else if (query instanceof ReconnectRequest) {
      return reconnect((ReconnectRequest) query);
    } else if (query instanceof SignOffRequest) {
      return signOff((SignOffRequest) query);
    } else if (query instanceof ListPartitionsRequest) {
      ListPartitionsRequest req = (ListPartitionsRequest) query;
      RepositoryData repositoryData = repository();
      SerializationChunk chunk =
          locked(
              repositoryData.lock.readLock(),
              () -> {
                List<SerializedClassifierInstance> roots = new ArrayList<>();
                for (String partitionId : repositoryData.partitionIDs) {
                  SerializedClassifierInstance root = repositoryData.nodesByID.get(partitionId);
                  if (root != null) {
                    roots.add(root);
                  }
                }
                return toChunk(repositoryData, roots);
              });
      return new ListPartitionsResponse(req.queryId, chunk);
    } else if (query instanceof ListAndSubscribePartitionsRequest) {
      return listAndSubscribe((ListAndSubscribePartitionsRequest) query);
    } else if (query instanceof SubscribeToPartitionContentsRequest) {
      return subscribe((SubscribeToPartitionContentsRequest) query);
    } else if (query instanceof UnsubscribeFromPartitionContentsRequest) {
      UnsubscribeFromPartitionContentsRequest req = (UnsubscribeFromPartitionContentsRequest) query;
      ParticipationManager.Participation participation = activeParticipation();
      if (participation == null) return invalidParticipation(req.queryId);
      participationManager().unsubscribeFromPartition(participation, req.partition);
      return new UnsubscribeFromPartitionContentsResponse(req.queryId);
    }
    return new ErrorResponse(
        query.queryId,
        CustomErrorCode.NOT_IMPLEMENTED,
        "Unsupported query type: " + query.getClass().getName());
  }

  //
  // Participations
  //

  private @NotNull DeltaQueryResponse signOn(@NotNull SignOnRequest req) {
    ErrorResponse error =
        checkVersionAndRepository(req.queryId, req.deltaProtocolVersion, req.repositoryId);
    if (error != null) return error;
    ParticipationManager participationManager = participationManager();
    // Binding while holding the write lock, so that no event is being routed meanwhile
    return locked(
        repository().lock.writeLock(),
        () -> {
          ParticipationManager.Participation participation =
              participationManager.createParticipation(req.clientId, req.deltaProtocolVersion);
          participationManager.bind(participation, session);
          return new SignOnResponse(req.queryId, participation.id);
        });
  }

  private @NotNull DeltaQueryResponse reconnect(@NotNull ReconnectRequest req) {
    ErrorResponse error =
        checkVersionAndRepository(req.queryId, req.deltaProtocolVersion, req.repositoryId);
    if (error != null) return error;
    ParticipationManager participationManager = participationManager();
    return locked(
        repository().lock.writeLock(),
        () -> {
          ParticipationManager.Participation participation =
              participationManager.getActiveParticipation(req.participationId);
          if (participation == null) {
            return new ErrorResponse(
                req.queryId,
                StandardErrorCode.INVALID_PARTICIPATION,
                "Unknown participation: " + req.participationId);
          }
          if (!participation.clientId.equals(req.clientId)
              || participation.deltaProtocolVersion != req.deltaProtocolVersion) {
            return new ErrorResponse(
                req.queryId,
                StandardErrorCode.INVALID_PARTICIPATION,
                "Participation "
                    + req.participationId
                    + " was not started by client "
                    + req.clientId
                    + " with protocol version "
                    + req.deltaProtocolVersion.toWireString());
          }
          // The participation is resumed on this connection: it keeps its subscriptions and its
          // sequence numbers. Events are not buffered while a participation is disconnected, so
          // the last sequence number sent tells the client whether it missed any event.
          participationManager.bind(participation, session);
          return new ReconnectResponse(req.queryId, participation.getLastSentSequenceNumber());
        });
  }

  private @NotNull DeltaQueryResponse signOff(@NotNull SignOffRequest req) {
    ParticipationManager participationManager = participationManager();
    return locked(
        repository().lock.writeLock(),
        () -> {
          ParticipationManager.Participation participation = session.participation;
          if (!participationManager.isActive(participation)) {
            return invalidParticipation(req.queryId);
          }
          participationManager.drop(participation);
          return new SignOffResponse(req.queryId);
        });
  }

  /**
   * Checks the protocol version and the repository of SignOn and Reconnect: returns the error
   * response if they are not valid, null otherwise.
   */
  private @Nullable ErrorResponse checkVersionAndRepository(
      @NotNull String queryId,
      @Nullable DeltaProtocolVersion version,
      @Nullable String repositoryId) {
    // An unknown version is read as null by the message serialization
    if (version == null) {
      return new ErrorResponse(
          queryId,
          StandardErrorCode.UNSUPPORTED_PROTOCOL_VERSION,
          "Unsupported delta protocol version: supported versions are " + supportedVersions());
    }
    if (!session.repositoryName.equals(repositoryId)) {
      return new ErrorResponse(
          queryId, StandardErrorCode.UNKNOWN_REPOSITORY, "Unknown repository: " + repositoryId);
    }
    return null;
  }

  private static @NotNull String supportedVersions() {
    StringBuilder sb = new StringBuilder();
    for (DeltaProtocolVersion version : DeltaProtocolVersion.values()) {
      if (sb.length() > 0) sb.append(", ");
      sb.append(version.toWireString());
    }
    return sb.toString();
  }

  //
  // Subscriptions
  //

  private @NotNull DeltaQueryResponse listAndSubscribe(
      @NotNull ListAndSubscribePartitionsRequest req) {
    ParticipationManager.Participation participation = activeParticipation();
    if (participation == null) return invalidParticipation(req.queryId);
    ParticipationManager participationManager = participationManager();
    RepositoryData repositoryData = repository();
    // Subscribing while holding the lock, no change can be made to the partitions between their
    // retrieval and the subscription without the participation being notified
    SerializationChunk chunk =
        locked(
            repositoryData.lock.readLock(),
            () -> {
              List<SerializedClassifierInstance> nodes = new ArrayList<>();
              for (String partitionId : repositoryData.partitionIDs) {
                if (repositoryData.nodesByID.containsKey(partitionId)) {
                  repositoryData.retrieve(partitionId, Integer.MAX_VALUE, nodes);
                  participationManager.subscribeToPartition(participation, partitionId);
                }
              }
              participationManager.subscribeToPartitionList(participation);
              return toChunk(repositoryData, nodes);
            });
    // The in-memory server never splits the response, so split is always false
    return new ListAndSubscribePartitionsResponse(req.queryId, chunk, false);
  }

  private @NotNull DeltaQueryResponse subscribe(@NotNull SubscribeToPartitionContentsRequest req) {
    ParticipationManager.Participation participation = activeParticipation();
    if (participation == null) return invalidParticipation(req.queryId);
    ParticipationManager participationManager = participationManager();
    RepositoryData repositoryData = repository();
    // Subscribing while holding the lock, no change can be made to the partition between the
    // retrieval and the subscription without the participation being notified
    List<SerializedClassifierInstance> nodes =
        locked(
            repositoryData.lock.readLock(),
            () -> {
              if (!repositoryData.partitionIDs.contains(req.partition)) {
                return null;
              }
              List<SerializedClassifierInstance> retrieved = new ArrayList<>();
              repositoryData.retrieve(req.partition, Integer.MAX_VALUE, retrieved);
              participationManager.subscribeToPartition(participation, req.partition);
              return retrieved;
            });
    if (nodes == null) {
      return new ErrorResponse(
          req.queryId, StandardErrorCode.UNKNOWN_NODE, "Unknown partition: " + req.partition);
    }
    return new SubscribeToPartitionContentsResponse(req.queryId, toChunk(repositoryData, nodes));
  }

  //
  // Support
  //

  private @NotNull RepositoryData repository() {
    return inMemoryServer.getRepository(session.repositoryName);
  }

  private @NotNull ParticipationManager participationManager() {
    return inMemoryServer.participationManager(session.repositoryName);
  }

  /** The active participation bound to this connection, or null. */
  private @Nullable ParticipationManager.Participation activeParticipation() {
    ParticipationManager.Participation participation = session.participation;
    return participationManager().isActive(participation) ? participation : null;
  }

  private static @NotNull ErrorResponse invalidParticipation(@NotNull String queryId) {
    return new ErrorResponse(
        queryId,
        StandardErrorCode.INVALID_PARTICIPATION,
        "No active participation: sign on or reconnect first");
  }

  /** Runs the given code while holding the given lock. */
  private static <T> T locked(@NotNull Lock lock, @NotNull Supplier<T> code) {
    lock.lock();
    try {
      return code.get();
    } finally {
      lock.unlock();
    }
  }

  private static @NotNull SerializationChunk toChunk(
      @NotNull RepositoryData repositoryData, @NotNull List<SerializedClassifierInstance> nodes) {
    LionWebVersion version = repositoryData.configuration.getLionWebVersion();
    if (nodes.isEmpty()) {
      SerializationChunk empty = new SerializationChunk();
      empty.setSerializationFormatVersion(version.getVersionString());
      return empty;
    }
    return SerializationChunk.fromNodes(version, Objects.requireNonNull(nodes));
  }
}
