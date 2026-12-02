package io.lionweb.client.delta;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.HistorySupport;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.client.inmemory.InMemoryServer;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import org.jetbrains.annotations.NotNull;

public abstract class AbstractDeltaProtocolTest {

  /** The id of the repository created by {@link #createServerWithRepository()}. */
  protected static final String REPOSITORY_ID = "MyRepo";

  protected @NotNull InMemoryServer createServerWithRepository() {
    InMemoryServer server = new InMemoryServer();
    server.createRepository(
        new RepositoryConfiguration(
            REPOSITORY_ID, LionWebVersion.v2024_1, HistorySupport.DISABLED));
    return server;
  }

  protected @NotNull DeltaChannel prepareChannel(@NotNull InMemoryServer server) {
    DeltaChannel channel = new InMemoryDeltaChannel();
    server.monitorDeltaChannel(REPOSITORY_ID, channel);
    return channel;
  }

  protected JsonSerialization serialization() {
    return SerializationProvider.getStandardJsonSerialization(LionWebVersion.v2024_1);
  }
}
