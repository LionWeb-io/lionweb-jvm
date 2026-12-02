package io.lionweb.client.inmemory;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.HistorySupport;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.client.delta.DeltaChannel;
import io.lionweb.client.delta.DeltaProtocolVersion;
import io.lionweb.client.delta.InMemoryDeltaChannel;
import io.lionweb.client.delta.messages.commands.children.AddChild;
import io.lionweb.client.delta.messages.commands.children.DeleteChild;
import io.lionweb.client.delta.messages.commands.children.MoveChildInSameContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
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
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * JMH benchmark for the delta commands handled by the {@link InMemoryServer}, sent through an
 * {@link InMemoryDeltaChannel}. The participation sending the commands is not subscribed to the
 * partition and no event receiver is registered on the channel: since 1.6.0 the sender always gets
 * the events of its own commands, so they are created, but not delivered to anyone.
 *
 * <p>It only uses the public API, so that the same source can be compiled against different
 * versions of the server, to compare them.
 *
 * <p>Run it with {@code ./gradlew :client:jmh -PjmhArgs="InMemoryDeltaCommandsBenchmark"}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(
    value = 2,
    jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
@State(Scope.Thread)
public class InMemoryDeltaCommandsBenchmark {

  private static final String REPO = "bench";
  private static final MetaPointer PARTITION = MetaPointer.get("bench-lang", "1", "Partition");
  private static final MetaPointer ITEM = MetaPointer.get("bench-lang", "1", "Item");
  private static final MetaPointer CHILDREN = MetaPointer.get("bench-lang", "1", "children");
  private static final MetaPointer NAME = MetaPointer.get("bench-lang", "1", "name");

  /** The number of children of the partition, all in the same containment. */
  @Param({"10", "10000"})
  public int children;

  private DeltaChannel channel;
  private String participationId;
  private int counter;

  @Setup
  public void setup() {
    InMemoryServer server = new InMemoryServer();
    server.createRepository(
        new RepositoryConfiguration(REPO, LionWebVersion.v2024_1, HistorySupport.DISABLED));
    SerializedClassifierInstance partition = new SerializedClassifierInstance("p", PARTITION);
    server.createPartitionFromChunk(REPO, List.of(partition));
    List<SerializedClassifierInstance> nodes = new ArrayList<>(children + 1);
    SerializedClassifierInstance updated = new SerializedClassifierInstance("p", PARTITION);
    nodes.add(updated);
    for (int i = 0; i < children; i++) {
      SerializedClassifierInstance child = new SerializedClassifierInstance("c" + i, ITEM);
      child.setParentNodeID("p");
      child.setPropertyValue(NAME, "child " + i);
      updated.addChild(CHILDREN, child.getID());
      nodes.add(child);
    }
    server.store(REPO, nodes);
    channel = new InMemoryDeltaChannel();
    server.monitorDeltaChannel(REPO, channel);
    participationId =
        ((SignOnResponse)
                channel.sendQuery(
                    queryId ->
                        new SignOnRequest(queryId, DeltaProtocolVersion.v2026_1, "bench", REPO)))
            .participationId;
  }

  /** Adds a child at the end of the partition, then deletes it. */
  @Benchmark
  public void addAndDeleteChild() {
    String id = "new-" + counter++;
    SerializedClassifierInstance child = new SerializedClassifierInstance(id, ITEM);
    child.setParentNodeID("p");
    SerializationChunk chunk = SerializationChunk.fromNodes(LionWebVersion.v2024_1, List.of(child));
    channel.sendCommand(
        participationId, commandId -> new AddChild(commandId, "p", chunk, CHILDREN, children));
    channel.sendCommand(
        participationId, commandId -> new DeleteChild(commandId, "p", CHILDREN, children, id));
  }

  @Benchmark
  public void changeProperty() {
    String value = "value " + counter++;
    channel.sendCommand(
        participationId, commandId -> new ChangeProperty(commandId, "c0", NAME, value));
  }

  /** Moves the first child to the end of the containment, and back. */
  @Benchmark
  public void moveChildInSameContainment() {
    channel.sendCommand(
        participationId,
        commandId ->
            new MoveChildInSameContainmentInSameParent(
                commandId, children - 1, "c0", "p", CHILDREN, 0));
    channel.sendCommand(
        participationId,
        commandId ->
            new MoveChildInSameContainmentInSameParent(
                commandId, -(children - 1), "c0", "p", CHILDREN, children - 1));
  }
}
