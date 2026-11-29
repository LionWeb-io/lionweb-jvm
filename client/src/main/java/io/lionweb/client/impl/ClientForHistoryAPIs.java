package io.lionweb.client.impl;

import io.lionweb.client.api.HistoryAPIClient;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.model.Node;
import java.io.IOException;
import java.util.*;
import org.jetbrains.annotations.NotNull;

/**
 * HTTP client implementation of {@link HistoryAPIClient} for retrieving historical versions of
 * nodes.
 */
public class ClientForHistoryAPIs extends LionWebClientImplHelper implements HistoryAPIClient {

  public ClientForHistoryAPIs(ClientConfiguration clientConfiguration) {
    super(clientConfiguration);
  }

  @Override
  public @NotNull List<Node> listPartitions(@NotNull RepositoryVersionToken repoVersion)
      throws IOException {
    Objects.requireNonNull(repoVersion, "repoVersion should not be null");
    Map<String, String> params = new HashMap<>();
    params.put("repoVersion", repoVersion.getToken());
    return listPartitionsNodes("/history/listPartitions", params);
  }

  @Override
  public @NotNull List<Node> retrieve(
      @NotNull RepositoryVersionToken repoVersion, @NotNull List<String> nodeIds, int limit)
      throws IOException {
    Objects.requireNonNull(repoVersion, "repoVersion should not be null");
    Objects.requireNonNull(nodeIds, "nodeIds should not be null");
    if (nodeIds.isEmpty()) {
      return List.of();
    }
    Map<String, String> params = new HashMap<>();
    params.put("depthLimit", String.valueOf(limit));
    params.put("repoVersion", String.valueOf(repoVersion.getToken()));
    return retrieveRoots("/history/retrieve", nodeIds, params);
  }
}
