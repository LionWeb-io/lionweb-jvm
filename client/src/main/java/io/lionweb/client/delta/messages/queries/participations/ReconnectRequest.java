package io.lionweb.client.delta.messages.queries.participations;

import io.lionweb.client.delta.DeltaProtocolVersion;
import io.lionweb.client.delta.messages.DeltaQuery;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Query sent by a client to resume an interrupted participation, replaying missed events.
 *
 * @see <a href="https://lionweb.io/specification/delta/delta-api.html">LionWeb Delta API
 *     specification</a>
 */
public final class ReconnectRequest extends DeltaQuery {
  /** The version of the delta protocol (e.g. "2026.1"). */
  public final @NotNull DeltaProtocolVersion deltaProtocolVersion;

  /** The identifier this client uses to identify itself. */
  public final @NotNull String clientId;

  /** The identifier of the repository the client wants to reconnect to. */
  public final @NotNull String repositoryId;

  /** The participation ID from the previous session. */
  public final @NotNull String participationId;

  /** The sequence number of the last event the client received. */
  public final long lastReceivedSequenceNumber;

  public ReconnectRequest(
      @NotNull String queryId,
      @NotNull DeltaProtocolVersion deltaProtocolVersion,
      @NotNull String clientId,
      @NotNull String repositoryId,
      @NotNull String participationId,
      long lastReceivedSequenceNumber) {
    super(queryId);
    Objects.requireNonNull(deltaProtocolVersion, "deltaProtocolVersion must not be null");
    Objects.requireNonNull(clientId, "clientId must not be null");
    Objects.requireNonNull(repositoryId, "repositoryId must not be null");
    this.deltaProtocolVersion = deltaProtocolVersion;
    this.clientId = clientId;
    this.repositoryId = repositoryId;
    Objects.requireNonNull(participationId, "participationId must not be null");
    this.participationId = participationId;
    this.lastReceivedSequenceNumber = lastReceivedSequenceNumber;
  }

  @Override
  public String toString() {
    return "ReconnectRequest{"
        + "deltaProtocolVersion="
        + deltaProtocolVersion
        + ", clientId='"
        + clientId
        + '\''
        + ", repositoryId='"
        + repositoryId
        + '\''
        + ", participationId='"
        + participationId
        + '\''
        + ", lastReceivedSequenceNumber="
        + lastReceivedSequenceNumber
        + ", queryId='"
        + queryId
        + '\''
        + ", additionalInfos="
        + additionalInfos
        + '}';
  }
}
