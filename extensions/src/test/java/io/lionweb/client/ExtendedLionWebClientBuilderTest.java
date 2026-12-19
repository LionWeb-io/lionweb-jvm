package io.lionweb.client;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import org.junit.jupiter.api.Test;

public class ExtendedLionWebClientBuilderTest {

  @Test
  public void builderCreatesAnExtendedClientWithoutAnExistingClient() {
    ExtendedLionWebClient.Builder builder = new ExtendedLionWebClient.Builder();
    builder.withVersion(LionWebVersion.v2023_1).withHostname("example.org").withPort(1234);

    ExtendedLionWebClient client = builder.build();

    assertEquals(LionWebVersion.v2023_1, client.getLionWebVersion());
  }
}
