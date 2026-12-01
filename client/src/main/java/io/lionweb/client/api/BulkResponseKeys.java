package io.lionweb.client.api;

/** Names of the members and message kinds used in the responses of the repository APIs. */
public final class BulkResponseKeys {
  public static final String SUCCESS = "success";
  public static final String MESSAGES = "messages";

  public static final String MESSAGE_KIND = "kind";
  public static final String MESSAGE_TEXT = "message";
  public static final String MESSAGE_DATA = "data";

  public static final String REPO_VERSION_KIND = "RepoVersion";
  public static final String REPO_VERSION_VERSION = "version";

  private BulkResponseKeys() {
    // Prevent instantiation
  }
}
