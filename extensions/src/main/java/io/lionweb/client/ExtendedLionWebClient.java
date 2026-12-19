package io.lionweb.client;

import io.lionweb.LionWebVersion;
import io.lionweb.client.impl.ClientConfiguration;
import io.lionweb.client.impl.ClientForAdditionalAPIs;
import io.lionweb.serialization.extensions.*;
import io.lionweb.serialization.extensions.AdditionalAPIClient;
import io.lionweb.serialization.extensions.BulkImport;
import io.lionweb.serialization.extensions.Compression;
import java.io.IOException;
import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A LionWeb client that adds extension APIs (bulk import, node tree inspection) on top of the
 * standard bulk API.
 */
public class ExtendedLionWebClient extends LionWebBulkClient implements AdditionalAPIClient {

  private final ClientForAdditionalAPIs additionalAPIs;

  // FIXME: this should be static, as it does not use the enclosing instance, but changing it is an
  // API change: today it can only be created from an existing client (client.new Builder()).
  @SuppressWarnings("ClassCanBeStatic")
  public class Builder extends LionWebBulkClient.Builder {
    @Override
    public ExtendedLionWebClient build() {
      ExtendedLionWebClient client =
          new ExtendedLionWebClient(
              lionWebVersion,
              hostname,
              port,
              authorizationToken,
              clientID,
              repository,
              connectTimeoutInSeconds,
              callTimeoutInSeconds);
      client.setResponseMessagesListener(responseMessagesListener);
      return client;
    }
  }

  public ExtendedLionWebClient(
      LionWebVersion lionWebVersion, String hostname, int port, String repository) {
    super(lionWebVersion, hostname, port, repository);
    ClientConfiguration conf = buildRepositoryConfiguration();
    this.additionalAPIs = new ClientForAdditionalAPIs(conf);
  }

  public ExtendedLionWebClient(
      LionWebVersion lionWebVersion,
      String hostname,
      int port,
      String authorizationToken,
      String clientID,
      String repository,
      long connectTimeoutInSeconds,
      long callTimeoutInSeconds) {
    super(
        lionWebVersion,
        hostname,
        port,
        authorizationToken,
        clientID,
        repository,
        connectTimeoutInSeconds,
        callTimeoutInSeconds);
    ClientConfiguration conf = buildRepositoryConfiguration();
    this.additionalAPIs = new ClientForAdditionalAPIs(conf);
  }

  @Override
  public void bulkImport(
      @Nonnull BulkImport bulkImport, TransferFormat transferFormat, Compression compression)
      throws IOException {
    additionalAPIs.bulkImport(bulkImport, transferFormat, compression);
  }

  @Override
  public List<NodeInfo> getNodeTree(List<String> nodeIDs, @Nullable Integer depthLimit)
      throws IOException {
    return additionalAPIs.getNodeTree(nodeIDs, depthLimit);
  }
}
