package io.lionweb.client.api;

import io.lionweb.LionWebVersion;
import io.lionweb.model.Node;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Provides methods for creating, deleting, storing, listing, and retrieving data partitions and
 * nodes within a repository.
 */
public interface BulkAPIClient {

  /** Retrieve depth meaning no limit: depthLimit is then omitted from the request. */
  int INFINITE_DEPTH = Integer.MAX_VALUE;

  @NotNull
  LionWebVersion getLionWebVersion();

  @Nullable
  RepositoryVersionToken createPartitions(List<Node> partitions) throws IOException;

  @Nullable
  default RepositoryVersionToken createPartitions(Node... partitions) throws IOException {
    return createPartitions(Arrays.asList(partitions));
  }

  @Nullable
  RepositoryVersionToken deletePartitions(List<String> ids) throws IOException;

  /** The partitions, without their descendants (depth limit 0). */
  List<Node> listPartitions() throws IOException;

  /**
   * The partitions, with their descendants up to the given depth limit ({@link #INFINITE_DEPTH} for
   * no limit), as defined by listPartitions in the 2026.1 bulk API specification. Only the
   * partitions are returned: the descendants retrieved are reachable from them. The default
   * implementation lists the partitions and then retrieves them.
   */
  default List<Node> listPartitions(int depthLimit) throws IOException {
    if (depthLimit < 0) {
      throw new IllegalArgumentException("depthLimit should be greater or equal to zero");
    }
    if (depthLimit == 0) {
      return listPartitions();
    }
    List<String> partitionIds = listPartitionsIDs();
    if (partitionIds.isEmpty()) {
      return Collections.emptyList();
    }
    return retrieve(partitionIds, depthLimit);
  }

  List<String> listPartitionsIDs() throws IOException;

  List<String> ids(int count) throws IOException;

  @Nullable
  RepositoryVersionToken store(List<Node> nodes) throws IOException;

  @Nullable
  default RepositoryVersionToken store(Node... nodes) throws IOException {
    return store(Arrays.asList(nodes));
  }

  List<Node> retrieve(List<String> nodeIds, int limit) throws IOException;

  default List<Node> retrieve(List<String> nodeIds) throws IOException {
    return retrieve(nodeIds, INFINITE_DEPTH);
  }
}
