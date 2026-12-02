package io.lionweb.client.inmemory;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.HistorySupport;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.client.delta.DeltaChannel;
import io.lionweb.client.delta.DeltaProtocolVersion;
import io.lionweb.client.delta.InMemoryDeltaChannel;
import io.lionweb.client.delta.messages.commands.children.AddChild;
import io.lionweb.client.delta.messages.commands.children.DeleteChild;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Group;
import org.openjdk.jmh.annotations.GroupThreads;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * JMH benchmark measuring how bulk and delta commands working on the same repository slow each
 * other down: each operation is measured alone, in a group of one thread, and together with the
 * others, in a group of three threads (a bulk {@code store}, a bulk {@code retrieve} and delta
 * commands). The operations work on different partitions of the same repository, so that they could
 * run in parallel if they did not wait for each other.
 *
 * <p>The repository does not keep the classifier index, so that the benchmark can also run against
 * versions of the server in which delta commands were not synchronized with the bulk commands.
 *
 * <p>It only uses the public API, so that the same source can be compiled against different
 * versions of the server, to compare them.
 *
 * <p>Run it with {@code ./gradlew :client:jmh -PjmhArgs="InMemoryBulkDeltaContentionBenchmark"}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(
    value = 2,
    jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
public class InMemoryBulkDeltaContentionBenchmark {

  private static final String REPO = "bench";
  private static final MetaPointer ITEM = MetaPointer.get("bench-lang", "1", "Item");
  private static final MetaPointer CHILDREN = MetaPointer.get("bench-lang", "1", "children");
  private static final MetaPointer NAME = MetaPointer.get("bench-lang", "1", "name");

  /** Nodes of the partition changed by the bulk store and of the one retrieved. */
  private static final int BULK_PARTITION_SIZE = 1000;

  /** Children of the partition changed by the delta commands. */
  private static final int DELTA_PARTITION_CHILDREN = 100;

  @State(Scope.Group)
  public static class Repository {
    InMemoryServer server;
    List<SerializedClassifierInstance> storeRequestA;
    List<SerializedClassifierInstance> storeRequestB;
    boolean flip;
    List<String> retrieved = List.of("read-0");
    DeltaChannel channel;
    String participationId;
    int counter;

    @Setup
    public void setup() {
      server = new InMemoryServer(false);
      server.createRepository(
          new RepositoryConfiguration(REPO, LionWebVersion.v2024_1, HistorySupport.DISABLED));
      server.createPartitionFromChunk(REPO, flatTree("write-", BULK_PARTITION_SIZE, "a"));
      server.createPartitionFromChunk(REPO, flatTree("read-", BULK_PARTITION_SIZE, "a"));
      server.createPartitionFromChunk(REPO, flatTree("delta-", DELTA_PARTITION_CHILDREN + 1, "a"));
      // Ten children of the written partition, with values changing at each store
      storeRequestA = flatTree("write-", BULK_PARTITION_SIZE, "b").subList(1, 11);
      storeRequestB = flatTree("write-", BULK_PARTITION_SIZE, "c").subList(1, 11);
      channel = new InMemoryDeltaChannel();
      server.monitorDeltaChannel(REPO, channel);
      participationId =
          ((SignOnResponse)
                  channel.sendQuery(
                      queryId ->
                          new SignOnRequest(queryId, DeltaProtocolVersion.v2026_1, "bench", REPO)))
              .participationId;
    }

    /** A partition whose other nodes are all its children. */
    static List<SerializedClassifierInstance> flatTree(String prefix, int size, String value) {
      List<SerializedClassifierInstance> nodes = new ArrayList<>(size);
      SerializedClassifierInstance root = new SerializedClassifierInstance(prefix + 0, ITEM);
      nodes.add(root);
      for (int i = 1; i < size; i++) {
        SerializedClassifierInstance child = new SerializedClassifierInstance(prefix + i, ITEM);
        child.setParentNodeID(root.getID());
        child.setPropertyValue(NAME, value + i);
        root.addChild(CHILDREN, child.getID());
        nodes.add(child);
      }
      return nodes;
    }

    Object store() {
      flip = !flip;
      return server.store(REPO, flip ? storeRequestA : storeRequestB);
    }

    Object retrieve() {
      return server.retrieve(REPO, retrieved, Integer.MAX_VALUE);
    }

    /** Adds a child at the end of the delta partition, then deletes it. */
    void addAndDeleteChild() {
      String id = "new-" + counter++;
      SerializedClassifierInstance child = new SerializedClassifierInstance(id, ITEM);
      child.setParentNodeID("delta-0");
      SerializationChunk chunk =
          SerializationChunk.fromNodes(LionWebVersion.v2024_1, List.of(child));
      int index = DELTA_PARTITION_CHILDREN;
      channel.sendCommand(
          participationId, commandId -> new AddChild(commandId, "delta-0", chunk, CHILDREN, index));
      channel.sendCommand(
          participationId, commandId -> new DeleteChild(commandId, "delta-0", CHILDREN, index, id));
    }
  }

  //
  // Each operation alone
  //

  @Benchmark
  @Group("storeAlone")
  @GroupThreads(1)
  public Object storeAlone(Repository repository) {
    return repository.store();
  }

  @Benchmark
  @Group("retrieveAlone")
  @GroupThreads(1)
  public Object retrieveAlone(Repository repository) {
    return repository.retrieve();
  }

  @Benchmark
  @Group("deltaAlone")
  @GroupThreads(1)
  public void deltaAlone(Repository repository) {
    repository.addAndDeleteChild();
  }

  //
  // All the operations together
  //

  @Benchmark
  @Group("mixed")
  @GroupThreads(1)
  public Object mixedStore(Repository repository) {
    return repository.store();
  }

  @Benchmark
  @Group("mixed")
  @GroupThreads(1)
  public Object mixedRetrieve(Repository repository) {
    return repository.retrieve();
  }

  @Benchmark
  @Group("mixed")
  @GroupThreads(1)
  public void mixedDelta(Repository repository) {
    repository.addAndDeleteChild();
  }
}
