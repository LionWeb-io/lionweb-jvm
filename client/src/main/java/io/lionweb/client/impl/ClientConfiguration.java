package io.lionweb.client.impl;

import io.lionweb.client.Protocol;
import io.lionweb.client.api.ResponseMessagesListener;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.utils.IdUtils;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import okhttp3.OkHttpClient;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Connection and authentication settings shared by all HTTP client implementations. */
public class ClientConfiguration {
  protected final Protocol protocol;
  private final String hostname;
  private final int port;
  private final String clientID;
  private final String repository;
  private final String authorizationToken;
  private final OkHttpClient httpClient;
  private final JsonSerialization jsonSerialization;
  private final @Nullable ResponseMessagesListener responseMessagesListener;

  /** Prefix of the generated command ids: the client id plus a random part, per configuration. */
  private final String commandIdPrefix;

  private final AtomicLong commandIdCounter = new AtomicLong();

  public ClientConfiguration(
      @NotNull Protocol protocol,
      @NotNull String hostname,
      int port,
      @Nullable String authorizationToken,
      @NotNull String clientID,
      @NotNull String repository,
      @NotNull OkHttpClient httpClient,
      @NotNull JsonSerialization jsonSerialization) {
    this(
        protocol,
        hostname,
        port,
        authorizationToken,
        clientID,
        repository,
        httpClient,
        jsonSerialization,
        null);
  }

  public ClientConfiguration(
      @NotNull Protocol protocol,
      @NotNull String hostname,
      int port,
      @Nullable String authorizationToken,
      @NotNull String clientID,
      @NotNull String repository,
      @NotNull OkHttpClient httpClient,
      @NotNull JsonSerialization jsonSerialization,
      @Nullable ResponseMessagesListener responseMessagesListener) {
    Objects.requireNonNull(protocol, "protocol cannot be null");
    Objects.requireNonNull(hostname, "hostname cannot be null");
    Objects.requireNonNull(clientID, "clientID cannot be null");
    Objects.requireNonNull(repository, "repository cannot be null");
    Objects.requireNonNull(httpClient, "httpClient cannot be null");
    Objects.requireNonNull(jsonSerialization, "jsonSerialization cannot be null");
    this.protocol = protocol;
    this.hostname = hostname;
    this.port = port;
    this.clientID = clientID;
    this.repository = repository;
    this.authorizationToken = authorizationToken;
    this.httpClient = httpClient;
    this.jsonSerialization = jsonSerialization;
    this.responseMessagesListener = responseMessagesListener;
    this.commandIdPrefix =
        IdUtils.cleanString(clientID)
            + "-"
            + Long.toString(ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE, 36)
            + "-";
  }

  /**
   * A new command id, for a bulk command (2026.1). Ids are made of the client id, a random part
   * chosen once per configuration (so that clients with the same id, or restarted clients, do not
   * reuse the ids) and a counter. They have the format of node ids.
   */
  public @NotNull String nextCommandId() {
    return commandIdPrefix + commandIdCounter.incrementAndGet();
  }

  public @NotNull Protocol getProtocol() {
    return protocol;
  }

  public @NotNull String getHostname() {
    return hostname;
  }

  public int getPort() {
    return port;
  }

  public @NotNull String getClientID() {
    return clientID;
  }

  public @NotNull String getRepository() {
    return repository;
  }

  public @Nullable String getAuthorizationToken() {
    return authorizationToken;
  }

  public @NotNull OkHttpClient getHttpClient() {
    return httpClient;
  }

  public @NotNull JsonSerialization getJsonSerialization() {
    return jsonSerialization;
  }

  /** The listener notified of the messages included in successful responses, if any. */
  public @Nullable ResponseMessagesListener getResponseMessagesListener() {
    return responseMessagesListener;
  }
}
