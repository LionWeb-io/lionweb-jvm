package io.lionweb.client.api;

import io.lionweb.LionWebVersion;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * In certain cases it is convenient to communicate with the repository without forcing a full
 * serialization or de-serialization of the data received. This is useful for performance reasons or
 * because we do not have the languages available, so we cannot proceed to a full deserialization.
 */
public interface ChunkLevelBulkAPIClient {
  @NotNull
  LionWebVersion getLionWebVersion();

  @NotNull
  List<String> ids(int count) throws IOException;

  @NotNull
  List<String> listPartitionsIDs() throws IOException;

  /**
   * The partitions, with their descendants up to the given depth limit ({@link
   * BulkAPIClient#INFINITE_DEPTH} for no limit), as defined by listPartitions in the 2026.1 bulk
   * API specification. The default implementation lists the partitions and then retrieves them.
   */
  @NotNull
  default List<SerializedClassifierInstance> listPartitionsAsChunk(int depthLimit)
      throws IOException {
    if (depthLimit < 0) {
      throw new IllegalArgumentException("depthLimit should be greater or equal to zero");
    }
    List<String> partitionIds = listPartitionsIDs();
    if (partitionIds.isEmpty()) {
      return Collections.emptyList();
    }
    return retrieveAsChunk(partitionIds, depthLimit);
  }

  @Nullable
  RepositoryVersionToken createPartitionsFromChunk(@NotNull List<SerializedClassifierInstance> data)
      throws IOException;

  @Nullable
  default RepositoryVersionToken createPartitionsFromChunk(
      @NotNull Stream<SerializedClassifierInstance> data) throws IOException {
    return createPartitionsFromChunk(data.collect(Collectors.toList()));
  }

  @Nullable
  default RepositoryVersionToken createPartitionsFromChunk(@NotNull SerializationChunk chunk)
      throws IOException {
    Objects.requireNonNull(chunk, "chunk should not be null");
    return createPartitionsFromChunk(chunk.getClassifierInstances());
  }

  @Nullable
  RepositoryVersionToken deletePartitions(List<String> ids) throws IOException;

  @Nullable
  RepositoryVersionToken storeChunk(@NotNull List<SerializedClassifierInstance> nodes)
      throws IOException;

  /**
   * Store the given nodes. Implementations may consume the stream while sending the request,
   * without holding all the nodes in memory (the HTTP client does so). The stream is not closed.
   */
  @Nullable
  default RepositoryVersionToken storeChunk(@NotNull Stream<SerializedClassifierInstance> nodes)
      throws IOException {
    return storeChunk(
        StreamSupport.stream(nodes.spliterator(), false).collect(Collectors.toList()));
  }

  @Nullable
  default RepositoryVersionToken storeChunk(@NotNull SerializationChunk chunk) throws IOException {
    Objects.requireNonNull(chunk, "chunk should not be null");
    return storeChunk(chunk.getClassifierInstances());
  }

  @NotNull
  List<SerializedClassifierInstance> retrieveAsChunk(@NotNull List<String> nodeIds, int limit)
      throws IOException;

  /**
   * Retrieve the given nodes and their descendants, up to the given depth. Implementations may
   * return the nodes while they are read from the response, without holding them all in memory (the
   * HTTP client does so): the returned stream should then be closed, e.g. with a try-with-resources
   * statement, if it is not consumed completely.
   */
  @NotNull
  default Stream<SerializedClassifierInstance> retrieveAsStreamChunk(
      @NotNull Stream<String> nodeIds, int limit) throws IOException {
    Objects.requireNonNull(nodeIds, "nodeIds should not be null");
    return retrieveAsChunk(nodeIds.collect(Collectors.toList()), limit).stream();
  }

  default @NotNull List<SerializedClassifierInstance> retrieveAsChunk(@NotNull List<String> nodeIds)
      throws IOException {
    return retrieveAsChunk(nodeIds, BulkAPIClient.INFINITE_DEPTH);
  }

  default @NotNull Stream<SerializedClassifierInstance> retrieveAsStreamChunk(
      @NotNull Stream<String> nodeIds) throws IOException {
    return retrieveAsStreamChunk(nodeIds, BulkAPIClient.INFINITE_DEPTH);
  }
}
