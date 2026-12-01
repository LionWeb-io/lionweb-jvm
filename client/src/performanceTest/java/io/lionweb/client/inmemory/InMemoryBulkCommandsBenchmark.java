package io.lionweb.client.inmemory;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.HistorySupport;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedContainmentValue;
import io.lionweb.serialization.data.SerializedPropertyValue;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;
import org.openjdk.jmh.annotations.AuxCounters;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * JMH benchmark for the bulk commands of the {@link InMemoryServer}: {@code store}, {@code
 * createPartitions}, {@code deletePartitions}, {@code retrieve}, {@code listPartitions} and {@code
 * ids}.
 *
 * <p>It only uses the public API of the {@link InMemoryServer}, so that the same source can be
 * compiled against different versions of the server, to compare them.
 *
 * <p>The nodes sent by the commands storing whole trees, or large parts of them, are built again
 * before each call (outside the measured time). They are thus new objects with new strings as ids,
 * as nodes just deserialized are: otherwise the hash codes cached in the strings by a previous call
 * would hide part of the cost of looking up the nodes. The benchmarks on small requests, which take
 * a few microseconds, alternate between two requests built once instead.
 *
 * <p>Run it with {@code ./gradlew :client:jmh -PjmhArgs="InMemoryBulkCommandsBenchmark -prof gc"}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(
    value = 3,
    jvmArgsAppend = {"-Xms4g", "-Xmx4g"})
public class InMemoryBulkCommandsBenchmark {

  private static final String REPO = "bench";
  private static final int CLASSIFIERS = 20;
  private static final MetaPointer[] CLASSIFIER = new MetaPointer[CLASSIFIERS];
  private static final MetaPointer[] CONTAINMENT = new MetaPointer[2];
  private static final MetaPointer[] PROPERTY = new MetaPointer[2];

  static {
    for (int i = 0; i < CLASSIFIERS; i++) {
      CLASSIFIER[i] = MetaPointer.get("bench-lang", "1.0", "Classifier" + i);
    }
    for (int i = 0; i < 2; i++) {
      CONTAINMENT[i] = MetaPointer.get("bench-lang", "1.0", "Containment" + i);
      PROPERTY[i] = MetaPointer.get("bench-lang", "1.0", "Property" + i);
    }
  }

  /** The shape of the trees. */
  public enum Shape {
    /**
     * Each node has 8 children, in two containments, and one node out of three has an annotation
     * instead of the last child. The nodes are sent level by level.
     */
    BALANCED,
    /**
     * The same tree as BALANCED, but each node is followed by its descendants: this is the order in
     * which a tree is serialized.
     */
    DEPTH_FIRST,
    /** All the nodes are children of the root: all but four are in the same containment. */
    WIDE,
    /** The root has chains of 100 nodes, each one the only child of the previous one. */
    DEEP
  }

  //
  // Building trees
  //

  /** The parent of each node of a tree: node 0 is the root, and parents precede their children. */
  static int[] parents(int size, Shape shape) {
    int[] parents = new int[size];
    parents[0] = -1;
    if (shape == Shape.DEPTH_FIRST) {
      // The position of each node of the balanced tree, when each node precedes its descendants
      int[] balanced = parents(size, Shape.BALANCED);
      int[] position = new int[size];
      int[] stack = new int[size];
      int top = 0;
      int next = 0;
      stack[top++] = 0;
      while (top > 0) {
        int node = stack[--top];
        position[node] = next++;
        for (int child = Math.min(size - 1, 8 * node + 8); child > 8 * node; child--) {
          stack[top++] = child;
        }
      }
      for (int i = 1; i < size; i++) {
        parents[position[i]] = position[balanced[i]];
      }
      return parents;
    }
    for (int i = 1; i < size; i++) {
      switch (shape) {
        case BALANCED:
          parents[i] = (i - 1) / 8;
          break;
        case WIDE:
          parents[i] = 0;
          break;
        case DEEP:
          parents[i] = (i - 1) % 100 == 0 ? 0 : i - 1;
          break;
        default:
          throw new IllegalStateException();
      }
    }
    return parents;
  }

  /**
   * Builds the nodes of a tree, given the parent of each node. The nodes are new instances, and so
   * are the strings they use as ids, as it happens for nodes which have been deserialized.
   *
   * @param propertySeed changing it changes the values of the properties of the nodes
   */
  static List<SerializedClassifierInstance> tree(String prefix, int[] parents, int propertySeed) {
    return tree(prefix, parents, propertySeed, i -> true);
  }

  /** Builds only the nodes of the tree with the given indexes, in the order of the tree. */
  static List<SerializedClassifierInstance> tree(
      String prefix, int[] parents, int propertySeed, IntPredicate included) {
    int size = parents.length;
    @SuppressWarnings("unchecked")
    List<String>[][] contained = new List[3][size];
    // How many children of each node have been seen
    int[] rank = new int[size];
    for (int i = 1; i < size; i++) {
      // The first children go in a containment and the following ones in another, as when a node
      // is serialized. Some nodes have an annotation too.
      int rankAmongSiblings = rank[parents[i]]++;
      if (!included.test(parents[i])) {
        continue;
      }
      int slot = rankAmongSiblings < 4 ? 0 : rankAmongSiblings == 7 && parents[i] % 3 == 0 ? 2 : 1;
      List<String>[] bySlot = contained[slot];
      if (bySlot[parents[i]] == null) {
        bySlot[parents[i]] = new ArrayList<>();
      }
      bySlot[parents[i]].add(prefix + i);
    }
    List<SerializedClassifierInstance> nodes = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      if (!included.test(i)) {
        continue;
      }
      SerializedClassifierInstance node =
          new SerializedClassifierInstance(prefix + i, CLASSIFIER[i % CLASSIFIERS]);
      if (parents[i] >= 0) {
        node.setParentNodeID(prefix + parents[i]);
      }
      node.unsafeAppendPropertyValue(SerializedPropertyValue.get(PROPERTY[0], "name" + i));
      node.unsafeAppendPropertyValue(
          SerializedPropertyValue.get(PROPERTY[1], Integer.toString(i + propertySeed)));
      for (int slot = 0; slot < 2; slot++) {
        if (contained[slot][i] != null) {
          node.unsafeAppendContainmentValue(
              new SerializedContainmentValue(CONTAINMENT[slot], contained[slot][i]));
        }
      }
      if (contained[2][i] != null) {
        node.setAnnotations(contained[2][i]);
      }
      nodes.add(node);
    }
    return nodes;
  }

  static List<SerializedClassifierInstance> tree(String prefix, int size, Shape shape) {
    return tree(prefix, parents(size, shape), 0);
  }

  static InMemoryServer newServer() {
    InMemoryServer server = new InMemoryServer();
    server.createRepository(
        new RepositoryConfiguration(REPO, LionWebVersion.v2023_1, HistorySupport.DISABLED));
    return server;
  }

  static SerializedClassifierInstance emptyRoot(String prefix) {
    return new SerializedClassifierInstance(prefix + 0, CLASSIFIER[0]);
  }

  static <T> List<T> pick(List<T> all, int... indexes) {
    List<T> res = new ArrayList<>(indexes.length);
    for (int index : indexes) {
      res.add(all.get(index));
    }
    return res;
  }

  /**
   * Measures the memory allocated by the commands, for the benchmarks which build their request
   * before each call: for those the allocation rate reported by the GC profiler of JMH includes the
   * request. It is reported as two secondary results, which JMH sums over the iterations: the bytes
   * allocated per call are {@code allocatedBytes / allocationCalls}.
   */
  @State(Scope.Thread)
  @AuxCounters(AuxCounters.Type.EVENTS)
  public static class Allocation {
    private static final com.sun.management.ThreadMXBean THREADS =
        (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private long bytes;
    private long calls;
    private long before;

    @Setup(Level.Iteration)
    public void reset() {
      bytes = 0;
      calls = 0;
    }

    void start() {
      before = THREADS.getThreadAllocatedBytes(Thread.currentThread().getId());
    }

    <T> T end(T result) {
      bytes += THREADS.getThreadAllocatedBytes(Thread.currentThread().getId()) - before;
      calls++;
      return result;
    }

    public long allocatedBytes() {
      return bytes;
    }

    public long allocationCalls() {
      return calls;
    }
  }

  //
  // Storing new trees
  //

  @State(Scope.Thread)
  public static class NewTree {
    @Param({"1000", "10000", "100000"})
    public int size;

    @Param({"BALANCED", "DEPTH_FIRST", "WIDE", "DEEP"})
    public Shape shape;

    int[] parents;
    List<SerializedClassifierInstance> emptyPartition;
    List<SerializedClassifierInstance> nodes;

    @Setup(Level.Trial)
    public void setup() {
      parents = parents(size, shape);
    }

    @Setup(Level.Invocation)
    public void buildNodes() {
      emptyPartition = Collections.singletonList(emptyRoot("n"));
      nodes = tree("n", parents, 0);
    }
  }

  /** Creates an empty partition in an empty repository, then stores a whole tree in it. */
  @Benchmark
  public Object storeNewTree(NewTree state, Allocation allocation) {
    allocation.start();
    InMemoryServer server = newServer();
    server.createPartitionFromChunk(REPO, state.emptyPartition);
    server.store(REPO, state.nodes);
    return allocation.end(server);
  }

  /** Creates a partition with its whole tree, in an empty repository. */
  @Benchmark
  public Object createPartitionWithTree(NewTree state, Allocation allocation) {
    allocation.start();
    InMemoryServer server = newServer();
    server.createPartitionFromChunk(REPO, state.nodes);
    return allocation.end(server);
  }

  //
  // Updating existing trees
  //

  /** A repository with a partition holding a balanced tree. */
  @State(Scope.Thread)
  public abstract static class StoredTree {
    @Param({"10000", "100000"})
    public int size;

    int[] parents;
    InMemoryServer server;
    int calls;
    List<SerializedClassifierInstance> request;

    /** To be called by the setup of the subclasses. */
    void createRepository() {
      parents = parents(size, Shape.BALANCED);
      server = newServer();
      server.createPartitionFromChunk(REPO, tree("n", parents, 0));
    }
  }

  @State(Scope.Thread)
  public static class ChangedProperties extends StoredTree {
    @Setup(Level.Trial)
    public void setup() {
      createRepository();
    }

    @Setup(Level.Invocation)
    public void buildRequest() {
      request = tree("n", parents, ++calls, i -> i % 10 == 3);
    }
  }

  /** Stores one node out of ten of an existing tree, changing only their properties. */
  @Benchmark
  public Object storeChangingPropertiesOfOneNodeOutOfTen(
      ChangedProperties state, Allocation allocation) {
    allocation.start();
    return allocation.end(state.server.store(REPO, state.request));
  }

  @State(Scope.Thread)
  public static class WholeTree extends StoredTree {
    @Setup(Level.Trial)
    public void setup() {
      createRepository();
    }

    @Setup(Level.Invocation)
    public void buildRequest() {
      request = tree("n", parents, ++calls);
    }
  }

  /** Stores again all the nodes of an existing tree, changing only their properties. */
  @Benchmark
  public Object storeWholeExistingTree(WholeTree state, Allocation allocation) {
    allocation.start();
    return allocation.end(state.server.store(REPO, state.request));
  }

  @State(Scope.Thread)
  public static class MovedSubtrees extends StoredTree {
    int[] movedParents;
    boolean[] involved;

    @Setup(Level.Trial)
    public void setup() {
      createRepository();
      // Node 1000 + 10 * k goes under node 5000 + k
      movedParents = parents.clone();
      involved = new boolean[size];
      for (int k = 0; k < 100; k++) {
        int moved = 1000 + 10 * k;
        involved[parents[moved]] = true;
        involved[5000 + k] = true;
        involved[moved] = true;
        movedParents[moved] = 5000 + k;
      }
    }

    @Setup(Level.Invocation)
    public void buildRequest() {
      // The subtrees are moved at odd calls, and moved back at even calls
      request = tree("n", ++calls % 2 == 1 ? movedParents : parents, 0, i -> involved[i]);
    }
  }

  /**
   * Moves 100 subtrees to another parent, sending the old parent, the new parent and the root of
   * each subtree (300 nodes).
   */
  @Benchmark
  public Object storeMoving100Subtrees(MovedSubtrees state, Allocation allocation) {
    allocation.start();
    return allocation.end(state.server.store(REPO, state.request));
  }

  //
  // Small commands on a large repository, with many partitions
  //

  @State(Scope.Thread)
  public static class LargeRepository {
    static final int PARTITIONS = 10_000;
    static final int PARTITION_SIZE = 100;

    InMemoryServer server;
    boolean flip;
    List<SerializedClassifierInstance> leavesA;
    List<SerializedClassifierInstance> leavesB;
    List<SerializedClassifierInstance> movedA;
    List<SerializedClassifierInstance> movedB;
    List<SerializedClassifierInstance> smallPartition;
    List<String> smallPartitionId;
    List<String> tenLeaves = new ArrayList<>();
    List<String> onePartition;

    @Setup(Level.Trial)
    public void setup() {
      server = newServer();
      int[] parents = parents(PARTITION_SIZE, Shape.BALANCED);
      for (int p = 0; p < PARTITIONS; p++) {
        server.createPartitionFromChunk(REPO, tree("p" + p + "-", parents, 0));
      }
      String prefix = "p" + (PARTITIONS / 2) + "-";
      int[] leaves = new int[10];
      for (int i = 0; i < leaves.length; i++) {
        leaves[i] = 50 + i * 5;
        tenLeaves.add(prefix + leaves[i]);
      }
      leavesA = pick(tree(prefix, parents, 1), leaves);
      leavesB = pick(tree(prefix, parents, 2), leaves);

      // Node 99 moves from node 12 to node 3
      int[] movedParents = parents.clone();
      movedParents[99] = 3;
      movedA = pick(tree(prefix, parents, 0), 12, 3, 99);
      movedB = pick(tree(prefix, movedParents, 0), 12, 3, 99);

      smallPartition = tree("small-", 10, Shape.BALANCED);
      smallPartitionId = Collections.singletonList("small-0");
      onePartition = Collections.singletonList(prefix + 0);
    }
  }

  /** Stores 10 existing leaves, in a repository with 1M nodes in 10k partitions. */
  @Benchmark
  public Object storeTenLeavesInLargeRepository(LargeRepository state) {
    state.flip = !state.flip;
    return state.server.store(REPO, state.flip ? state.leavesA : state.leavesB);
  }

  /** Moves a leaf to another parent, in a repository with 1M nodes in 10k partitions. */
  @Benchmark
  public Object storeMovingLeafInLargeRepository(LargeRepository state) {
    state.flip = !state.flip;
    return state.server.store(REPO, state.flip ? state.movedB : state.movedA);
  }

  /** Creates and deletes a partition of 10 nodes, in a repository with 10k partitions. */
  @Benchmark
  public Object createAndDeleteSmallPartitionInLargeRepository(LargeRepository state) {
    state.server.createPartitionFromChunk(REPO, state.smallPartition);
    return state.server.deletePartitions(REPO, state.smallPartitionId);
  }

  /** Lists the partitions of a repository with 10k partitions. */
  @Benchmark
  public Object listPartitionsInLargeRepository(LargeRepository state) {
    return state.server.listPartitionIDs(REPO);
  }

  /** Retrieves 10 nodes, without their children, from a repository with 1M nodes. */
  @Benchmark
  public Object retrieveTenNodesInLargeRepository(LargeRepository state) {
    return state.server.retrieve(REPO, state.tenLeaves, 0);
  }

  /** Retrieves a partition of 100 nodes from a repository with 1M nodes. */
  @Benchmark
  public Object retrievePartitionInLargeRepository(LargeRepository state) {
    return state.server.retrieve(REPO, state.onePartition, Integer.MAX_VALUE);
  }

  //
  // Deleting and retrieving large partitions
  //

  @State(Scope.Thread)
  public static class ExistingTree {
    @Param({"10000", "100000"})
    public int size;

    InMemoryServer server;
    int[] parents;
    List<String> partitionId = Collections.singletonList("n0");

    @Setup(Level.Trial)
    public void setup() {
      server = newServer();
      parents = parents(size, Shape.BALANCED);
      // Other content, which is not touched
      server.createPartitionFromChunk(REPO, tree("other", parents, 0));
    }

    @Setup(Level.Invocation)
    public void createPartition() {
      if (!server.listPartitionIDs(REPO).contains("n0")) {
        server.createPartitionFromChunk(REPO, tree("n", parents, 0));
      }
    }
  }

  /** Deletes a partition with its whole tree (the partition is created again before each call). */
  @Benchmark
  public Object deletePartitionWithTree(ExistingTree state, Allocation allocation) {
    allocation.start();
    return allocation.end(state.server.deletePartitions(REPO, state.partitionId));
  }

  /** Retrieves a whole partition. */
  @Benchmark
  public Object retrieveWholeTree(ExistingTree state) {
    return state.server.retrieve(REPO, state.partitionId, Integer.MAX_VALUE);
  }

  //
  // Generating ids
  //

  @State(Scope.Thread)
  public static class Ids {
    @Param({"1000", "100000", "1000000"})
    public int count;

    InMemoryServer server;

    @Setup(Level.Trial)
    public void setup() {
      server = newServer();
      server.createPartitionFromChunk(REPO, tree("n", 1000, Shape.BALANCED));
    }
  }

  /** Asks for new ids (the {@code ids} command of the bulk API). */
  @Benchmark
  public Object ids(Ids state) {
    return state.server.ids(REPO, state.count);
  }
}
