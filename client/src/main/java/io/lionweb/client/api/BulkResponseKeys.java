package io.lionweb.client.api;

/** Names of the members and message kinds used in the responses of the repository APIs. */
public final class BulkResponseKeys {
  public static final String SUCCESS = "success";

  /**
   * The member listing the messages of a response, as named up to the 2024.1 bulk API
   * specification. Since 2026.1 the member is {@link #ADDITIONAL_INFOS}.
   */
  public static final String MESSAGES = "messages";

  /**
   * The member listing the additional infos of a response, as named since the 2026.1 bulk API
   * specification. It replaces {@link #MESSAGES}.
   */
  public static final String ADDITIONAL_INFOS = "additionalInfos";

  public static final String MESSAGE_KIND = "kind";
  public static final String MESSAGE_TEXT = "message";
  public static final String MESSAGE_DATA = "data";

  /** The optional flag of an additional info asking to copy it to the resulting delta events. */
  public static final String MESSAGE_DISTRIBUTE = "distribute";

  public static final String REPO_VERSION_KIND = "RepoVersion";
  public static final String REPO_VERSION_VERSION = "version";

  /**
   * The query parameter carrying the command id of a bulk command (2026.1). The specification
   * defines no HTTP binding: like the other parameters of the commands, it is sent in the query
   * string.
   */
  public static final String COMMAND_ID = "commandId";

  /**
   * The query parameter carrying the additional infos of a bulk command request (2026.1), as a JSON
   * array. It is a query parameter, and not a member of the body, because the body of some commands
   * is the chunk itself (and the chunk can be streamed).
   */
  public static final String REQUEST_ADDITIONAL_INFOS = "additionalInfos";

  private BulkResponseKeys() {
    // Prevent instantiation
  }
}
