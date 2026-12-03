package io.lionweb.client.api;

import io.lionweb.utils.IdUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Optional parameters of a bulk command, introduced by the <a
 * href="https://lionweb.io/specification/2026.1/bulk/repo-access-api.html#parameter-types">2026.1
 * bulk API specification</a>: the command id and the additional infos of the request.
 *
 * <p>Both are sent as query parameters ({@code commandId} and {@code additionalInfos}, the latter
 * as a JSON array), as the specification defines no HTTP binding and the body of some commands is
 * the chunk itself. When no command id is given, the client generates one for each command.
 * Instances are immutable.
 *
 * <pre>{@code
 * client.store(nodes, BulkCommandOptions.withCommandId("my-command-1")
 *     .andAdditionalInfo(new ResponseMessage("Origin", "imported", Map.of("file", "a.txt"), true)));
 * }</pre>
 */
public final class BulkCommandOptions {
  /** No command id given (one is generated) and no additional infos. */
  public static final BulkCommandOptions DEFAULT =
      new BulkCommandOptions(null, Collections.emptyList());

  private final @Nullable String commandId;
  private final @NotNull List<ResponseMessage> additionalInfos;

  private BulkCommandOptions(
      @Nullable String commandId, @NotNull List<ResponseMessage> additionalInfos) {
    this.commandId = commandId;
    this.additionalInfos = additionalInfos;
  }

  /**
   * Options using the given command id. It must have the format of a node id, and be unique among
   * the commands of the client.
   */
  public static @NotNull BulkCommandOptions withCommandId(@NotNull String commandId) {
    return DEFAULT.andCommandId(commandId);
  }

  /** Options with the given additional infos, and a generated command id. */
  public static @NotNull BulkCommandOptions withAdditionalInfos(
      @NotNull List<ResponseMessage> additionalInfos) {
    return DEFAULT.andAdditionalInfos(additionalInfos);
  }

  /** A copy of these options using the given command id. */
  public @NotNull BulkCommandOptions andCommandId(@NotNull String commandId) {
    Objects.requireNonNull(commandId, "commandId should not be null");
    if (!IdUtils.isValidID(commandId)) {
      throw new IllegalArgumentException(
          "The command id must have the format of a node id, but it is '" + commandId + "'");
    }
    return new BulkCommandOptions(commandId, additionalInfos);
  }

  /** A copy of these options with the given additional infos, replacing the previous ones. */
  public @NotNull BulkCommandOptions andAdditionalInfos(
      @NotNull List<ResponseMessage> additionalInfos) {
    Objects.requireNonNull(additionalInfos, "additionalInfos should not be null");
    return new BulkCommandOptions(
        commandId, Collections.unmodifiableList(new ArrayList<>(additionalInfos)));
  }

  /** A copy of these options with the given additional info added to the previous ones. */
  public @NotNull BulkCommandOptions andAdditionalInfo(@NotNull ResponseMessage additionalInfo) {
    Objects.requireNonNull(additionalInfo, "additionalInfo should not be null");
    List<ResponseMessage> infos = new ArrayList<>(additionalInfos.size() + 1);
    infos.addAll(additionalInfos);
    infos.add(additionalInfo);
    return new BulkCommandOptions(commandId, Collections.unmodifiableList(infos));
  }

  /** The command id given by the caller, or null if the client should generate one. */
  public @Nullable String getCommandId() {
    return commandId;
  }

  public @NotNull List<ResponseMessage> getAdditionalInfos() {
    return additionalInfos;
  }

  @Override
  public String toString() {
    return "BulkCommandOptions{commandId="
        + commandId
        + ", additionalInfos="
        + additionalInfos
        + '}';
  }
}
