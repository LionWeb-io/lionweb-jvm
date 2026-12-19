package io.lionweb.client.api;

import java.util.List;
import org.jetbrains.annotations.NotNull;

/**
 * Receives the messages included in successful responses of the repository. Messages of failed
 * responses are instead available through {@link
 * io.lionweb.client.BulkRequestFailureException#getMessages()}.
 *
 * <p>The listener is invoked only when a response contains at least one message. It receives all
 * the messages, including those the client already interprets (such as {@code RepoVersion}).
 */
@FunctionalInterface
public interface ResponseMessagesListener {
  /**
   * Called with the messages contained in a response.
   *
   * @param url the URL of the request which produced the response
   * @param messages the messages contained in the response, never empty
   */
  void onMessages(@NotNull String url, @NotNull List<ResponseMessage> messages);
}
