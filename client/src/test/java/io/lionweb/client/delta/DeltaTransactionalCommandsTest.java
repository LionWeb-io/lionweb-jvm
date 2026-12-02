package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.ClassifierKey;
import io.lionweb.client.api.ClassifierResult;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.annotations.AddAnnotation;
import io.lionweb.client.delta.messages.commands.annotations.DeleteAnnotation;
import io.lionweb.client.delta.messages.commands.annotations.ReplaceAnnotation;
import io.lionweb.client.delta.messages.commands.children.AddChild;
import io.lionweb.client.delta.messages.commands.children.DeleteChild;
import io.lionweb.client.delta.messages.commands.children.MoveChildFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.commands.children.MoveChildInSameContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.children.ReplaceChild;
import io.lionweb.client.delta.messages.commands.partitions.AddPartition;
import io.lionweb.client.delta.messages.commands.partitions.DeletePartition;
import io.lionweb.client.delta.messages.commands.references.ChangeReference;
import io.lionweb.client.delta.messages.commands.references.DeleteReference;
import io.lionweb.client.delta.messages.events.ClassifierChanged;
import io.lionweb.client.delta.messages.events.CustomErrorCode;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.children.ChildDeleted;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.inmemory.InMemoryServer;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedReferenceValue;
import io.lionweb.validation.ValidationResult;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests that the delta commands handled by the in-memory server are transactional: a command which
 * is rejected leaves the repository exactly as it was, and delta commands are serialized with the
 * bulk commands working on the same repository.
 */
public class DeltaTransactionalCommandsTest extends AbstractDeltaProtocolTest {

  private static final String REPO = "MyRepo";
  private static final MetaPointer PART = MetaPointer.get("tx-lang", "1", "Part");
  private static final MetaPointer ITEM = MetaPointer.get("tx-lang", "1", "Item");
  private static final MetaPointer OTHER_ITEM = MetaPointer.get("tx-lang", "1", "OtherItem");
  private static final MetaPointer NOTE = MetaPointer.get("tx-lang", "1", "Note");
  private static final MetaPointer CH = MetaPointer.get("tx-lang", "1", "children");
  private static final MetaPointer REF = MetaPointer.get("tx-lang", "1", "ref");

  private InMemoryServer server;
  private DeltaChannel channel;
  private String participationId;
  private final List<DeltaEvent> events = Collections.synchronizedList(new ArrayList<>());

  /**
   * Prepares partition p, with p.children = [c1, c2], c1.children = [g1], c1 annotations = [a1] and
   * c2.ref = [c1], and the empty partition q.
   */
  @BeforeEach
  public void prepare() {
    server = createServerWithRepository();
    server.createPartitionFromChunk(REPO, List.of(node("p", PART, null), node("q", PART, null)));
    SerializedClassifierInstance p = node("p", PART, null, "c1", "c2");
    SerializedClassifierInstance c1 = node("c1", ITEM, "p", "g1");
    c1.addAnnotation("a1");
    SerializedClassifierInstance c2 = node("c2", ITEM, "p");
    c2.addReferenceValue(REF, new SerializedReferenceValue.Entry("c1", "c1"));
    server.store(REPO, List.of(p, c1, node("g1", ITEM, "c1"), node("a1", NOTE, "c1"), c2));
    channel = prepareChannel(server);
    participationId = signOn(channel, events);
  }

  private static SerializedClassifierInstance node(
      String id, MetaPointer classifier, String parent, String... children) {
    SerializedClassifierInstance node = new SerializedClassifierInstance(id, classifier);
    node.setParentNodeID(parent);
    for (String child : children) {
      node.addChild(CH, child);
    }
    return node;
  }

  private static SerializationChunk chunk(SerializedClassifierInstance... nodes) {
    return SerializationChunk.fromNodes(LionWebVersion.v2024_1, Arrays.asList(nodes));
  }

  private String signOn(DeltaChannel channel, List<DeltaEvent> receivedEvents) {
    String participation =
        ((SignOnResponse)
                channel.sendQuery(
                    queryId ->
                        new SignOnRequest(
                            queryId, DeltaProtocolVersion.v2026_1, "client", REPOSITORY_ID)))
            .participationId;
    channel.registerEventReceiver(
        new DeltaEventReceiver() {
          @Override
          public void receiveEvent(@NotNull DeltaEvent event) {
            receivedEvents.add(event);
          }

          @Override
          public @NotNull String getParticipationId() {
            return participation;
          }
        });
    return participation;
  }

  private static void assertNoErrorEvents(List<DeltaEvent> received) {
    assertTrue(
        received.stream().noneMatch(e -> e instanceof ErrorEvent), "Events received: " + received);
  }

  private void send(Function<String, DeltaCommand> commandProducer) {
    channel.sendCommand(participationId, commandProducer);
  }

  /** The whole content of the repository, as text, with the classifier index. */
  private String snapshot() {
    List<String> partitions = server.listPartitionIDs(REPO);
    String nodes =
        server.retrieve(REPO, partitions, Integer.MAX_VALUE).stream()
            .map(SerializedClassifierInstance::toString)
            .collect(Collectors.joining("\n"));
    return partitions + "\n" + nodes + "\n" + new TreeMap<>(indexAsText());
  }

  private Map<String, Set<String>> indexAsText() {
    Map<String, Set<String>> index = new HashMap<>();
    for (Map.Entry<ClassifierKey, ClassifierResult> entry :
        server.nodesByClassifier(REPO).entrySet()) {
      index.put(entry.getKey().toString(), new TreeSet<>(entry.getValue().getIds()));
    }
    return index;
  }

  /**
   * Sends the command and checks that it is rejected with the given error code, attributed to the
   * command, and that the repository is unchanged.
   */
  private void assertRejected(String errorCode, Function<String, DeltaCommand> commandProducer) {
    String before = snapshot();
    events.clear();
    send(commandProducer);
    assertEquals(1, events.size(), "Events received: " + events);
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, events.get(0));
    assertEquals(errorCode, error.errorCode, error.message);
    assertEquals(before, snapshot());
    assertTrue(server.checkConsistency().isSuccessful(), server.checkConsistency().toString());
  }

  //
  // Rejected commands leave the repository unchanged
  //

  @Test
  public void addChildWithExistingId() {
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS.code,
        id -> new AddChild(id, "p", chunk(node("g1", ITEM, "p")), CH, 0));
  }

  @Test
  public void addChildTakingAnExistingNode() {
    // The new child would take g1 from c1
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS.code,
        id -> new AddChild(id, "p", chunk(node("n", ITEM, "p", "g1")), CH, 0));
  }

  @Test
  public void addChildContainingUnknownNode() {
    assertRejected(
        StandardErrorCode.UNKNOWN_NODE.code,
        id -> new AddChild(id, "p", chunk(node("n", ITEM, "p", "missing")), CH, 0));
  }

  @Test
  public void addChildWithIndexOutOfRange() {
    assertRejected(
        StandardErrorCode.INDEX_OUT_OF_RANGE.code,
        id -> new AddChild(id, "p", chunk(node("n", ITEM, "p")), CH, 3));
  }

  @Test
  public void addChildWithTwoTrees() {
    assertRejected(
        CustomErrorCode.INVALID_TREE,
        id -> new AddChild(id, "p", chunk(node("n", ITEM, "p"), node("m", ITEM, "p")), CH, 0));
  }

  @Test
  public void addChildWithDescendantHavingWrongParent() {
    // The tree invariants are checked by the code shared with the bulk API
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH.code,
        id ->
            new AddChild(id, "p", chunk(node("n", ITEM, "p", "m"), node("m", ITEM, "c2")), CH, 0));
  }

  @Test
  public void addChildWithDuplicateNodes() {
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS.code,
        id ->
            new AddChild(
                id,
                "p",
                chunk(node("n", ITEM, "p", "m"), node("m", ITEM, "n"), node("m", ITEM, "n")),
                CH,
                0));
  }

  @Test
  public void deleteChildWithWrongIndex() {
    assertRejected(
        StandardErrorCode.INDEX_CHILD_MISMATCH.code, id -> new DeleteChild(id, "p", CH, 0, "c2"));
  }

  @Test
  public void deleteChildFromUnknownContainment() {
    assertRejected(
        StandardErrorCode.UNKNOWN_CONTAINMENT.code,
        id -> new DeleteChild(id, "p", MetaPointer.get("tx-lang", "1", "nope"), 0, "c1"));
  }

  @Test
  public void replaceChildWithWrongReplacedChild() {
    assertRejected(
        StandardErrorCode.INDEX_CHILD_MISMATCH.code,
        id -> new ReplaceChild(id, chunk(node("n", ITEM, "p")), "p", CH, 0, "c2"));
  }

  @Test
  public void replaceChildWithExistingNode() {
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS.code,
        id -> new ReplaceChild(id, chunk(node("n", ITEM, "p", "g1")), "p", CH, 1, "c2"));
  }

  @Test
  public void moveChildInSameContainmentWithInvalidOffset() {
    assertRejected(
        StandardErrorCode.INVALID_INDEX_OFFSET.code,
        id -> new MoveChildInSameContainmentInSameParent(id, 5, "c1", "p", CH, 0));
  }

  @Test
  public void moveChildUnderItsOwnDescendant() {
    assertRejected(
        StandardErrorCode.CIRCULAR_CONTAINMENT.code,
        id -> new MoveChildFromContainmentInOtherParent(id, "g1", CH, 0, "p", CH, 0, "c1"));
  }

  @Test
  public void moveChildWithWrongOldParent() {
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH.code,
        id -> new MoveChildFromContainmentInOtherParent(id, "q", CH, 0, "c1", CH, 0, "c2"));
  }

  @Test
  public void addAnnotationWithExistingId() {
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS.code,
        id -> new AddAnnotation(id, "c2", chunk(node("a1", NOTE, "c2")), 0));
  }

  @Test
  public void addAnnotationWithIndexOutOfRange() {
    assertRejected(
        StandardErrorCode.INDEX_OUT_OF_RANGE.code,
        id -> new AddAnnotation(id, "c1", chunk(node("a2", NOTE, "c1")), 2));
  }

  @Test
  public void deleteAnnotationWithWrongIndex() {
    assertRejected(
        StandardErrorCode.INDEX_OUT_OF_RANGE.code, id -> new DeleteAnnotation(id, "c1", 1, "a1"));
  }

  @Test
  public void replaceAnnotationWithWrongReplacedAnnotation() {
    assertRejected(
        StandardErrorCode.INDEX_ANNOTATION_MISMATCH.code,
        id -> new ReplaceAnnotation(id, chunk(node("a2", NOTE, "c1")), "c1", 0, "g1"));
  }

  @Test
  public void changeReferenceWithIndexOutOfRange() {
    assertRejected(
        StandardErrorCode.INDEX_OUT_OF_RANGE.code,
        id -> new ChangeReference(id, "c2", REF, 1, "c1", "c1", "g1", "g1"));
  }

  @Test
  public void deleteReferenceWithIndexOutOfRange() {
    assertRejected(
        StandardErrorCode.INDEX_OUT_OF_RANGE.code,
        id -> new DeleteReference(id, "c2", REF, 2, "c1", "c1"));
  }

  @Test
  public void addExistingPartition() {
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS.code,
        id -> new AddPartition(id, chunk(node("q", PART, null))));
  }

  @Test
  public void addPartitionTakingAnExistingNode() {
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS.code,
        id -> new AddPartition(id, chunk(node("r", PART, null, "c1"))));
  }

  @Test
  public void deleteNodeWhichIsNotAPartition() {
    assertRejected(StandardErrorCode.UNKNOWN_NODE.code, id -> new DeletePartition(id, "c1"));
  }

  @Test
  public void deleteUnknownPartition() {
    assertRejected(StandardErrorCode.UNKNOWN_NODE.code, id -> new DeletePartition(id, "nope"));
  }

  //
  // Accepted commands keep the classifier index up to date
  //

  @Test
  public void addAndDeleteChildUpdateTheClassifierIndex() {
    send(
        id ->
            new AddChild(
                id, "p", chunk(node("n", OTHER_ITEM, null, "m"), node("m", NOTE, "n")), CH, 2));
    assertNoErrorEvents(events);
    assertEquals(
        List.of("c1", "c2", "n"),
        server.retrieve(REPO, List.of("p"), 0).get(0).getContainmentValues(CH));
    assertEquals(
        Set.of("n"), indexAsText().get(new ClassifierKey("tx-lang", "OtherItem").toString()));
    assertEquals(
        Set.of("a1", "m"), indexAsText().get(new ClassifierKey("tx-lang", "Note").toString()));

    send(id -> new DeleteChild(id, "p", CH, 2, "n"));
    assertNoErrorEvents(events);
    assertNull(indexAsText().get(new ClassifierKey("tx-lang", "OtherItem").toString()));
    assertEquals(Set.of("a1"), indexAsText().get(new ClassifierKey("tx-lang", "Note").toString()));
    assertTrue(server.checkConsistency().isSuccessful());
  }

  @Test
  public void changeClassifierUpdatesTheClassifierIndex() {
    DeltaChannel observerChannel = prepareChannel(server);
    List<DeltaEvent> observed = new ArrayList<>();
    signOn(observerChannel, observed);
    observerChannel.sendQuery(
        queryId ->
            new io.lionweb.client.delta.messages.queries.subscriptions
                .SubscribeToPartitionContentsRequest(queryId, "p"));

    send(id -> new ChangeClassifier(id, "c2", OTHER_ITEM));

    assertEquals(OTHER_ITEM, server.retrieve(REPO, List.of("c2"), 0).get(0).getClassifier());
    assertEquals(
        Set.of("c2"), indexAsText().get(new ClassifierKey("tx-lang", "OtherItem").toString()));
    assertEquals(
        Set.of("c1", "g1"), indexAsText().get(new ClassifierKey("tx-lang", "Item").toString()));
    assertEquals(1, observed.size(), "Events received: " + observed);
    assertInstanceOf(ClassifierChanged.class, observed.get(0));
  }

  //
  // Delta commands running concurrently with bulk commands
  //

  /**
   * Several participations add and delete children of partition p through delta commands, while
   * bulk commands, on other threads, replace the subtree under c2 (in the same partition), create
   * and delete partitions, and retrieve the whole partition. Retrieving a partition while it is
   * being changed would fail, and unsynchronized changes would corrupt the trees or the classifier
   * index.
   */
  @Test
  public void deltaCommandsRunConcurrentlyWithBulkCommands() throws Exception {
    int deltaThreads = 4;
    int rounds = 150;
    ExecutorService executor = Executors.newFixedThreadPool(deltaThreads + 3);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> futures = new ArrayList<>();
    List<List<DeltaEvent>> receivedEvents = new ArrayList<>();
    for (int t = 0; t < deltaThreads; t++) {
      // Each thread uses its own channel and participation, which is not subscribed to any
      // partition: it receives only the events caused by its own commands
      DeltaChannel threadChannel = prepareChannel(server);
      List<DeltaEvent> threadEvents = Collections.synchronizedList(new ArrayList<>());
      receivedEvents.add(threadEvents);
      String threadParticipation = signOn(threadChannel, threadEvents);
      String prefix = "t" + t + "-";
      futures.add(
          executor.submit(
              () -> {
                start.await();
                for (int i = 0; i < rounds; i++) {
                  String childId = prefix + i;
                  String grandChildId = prefix + i + "-g";
                  threadChannel.sendCommand(
                      threadParticipation,
                      id ->
                          new AddChild(
                              id,
                              "c1",
                              chunk(
                                  node(childId, ITEM, "c1", grandChildId),
                                  node(grandChildId, NOTE, childId)),
                              CH,
                              0));
                  if (i % 2 == 1) {
                    // Deletes the child added in the previous round. Other threads may add
                    // children before it between finding its index and deleting it: the command
                    // is then rejected, and sent again
                    String previous = prefix + (i - 1);
                    while (true) {
                      List<String> children =
                          server.retrieve(REPO, List.of("c1"), 0).get(0).getContainmentValues(CH);
                      // The list is read without holding the lock of the repository: while other
                      // threads change it the node may not be found
                      int index = children.indexOf(previous);
                      if (index < 0) {
                        continue;
                      }
                      threadEvents.clear();
                      threadChannel.sendCommand(
                          threadParticipation,
                          id -> new DeleteChild(id, "c1", CH, index, previous));
                      assertEquals(1, threadEvents.size(), threadEvents.toString());
                      if (threadEvents.get(0) instanceof ChildDeleted) {
                        break;
                      }
                      ErrorEvent error = (ErrorEvent) threadEvents.get(0);
                      assertTrue(
                          error.errorCode.equals(StandardErrorCode.INDEX_CHILD_MISMATCH.code)
                              || error.errorCode.equals(StandardErrorCode.INDEX_OUT_OF_RANGE.code),
                          error.toString());
                    }
                  }
                }
                return null;
              }));
    }
    // Bulk store replacing the subtree under c2
    futures.add(
        executor.submit(
            () -> {
              start.await();
              for (int i = 0; i < rounds; i++) {
                String a = "b" + i + "-a";
                String b = "b" + i + "-b";
                SerializedClassifierInstance c2 = node("c2", ITEM, "p", a, b);
                c2.addReferenceValue(REF, new SerializedReferenceValue.Entry("c1", "c1"));
                server.store(REPO, List.of(c2, node(a, NOTE, "c2"), node(b, NOTE, "c2")));
              }
              return null;
            }));
    // Bulk creation and deletion of partitions
    futures.add(
        executor.submit(
            () -> {
              start.await();
              for (int i = 0; i < rounds; i++) {
                String partition = "bulk-" + i;
                server.createPartitionFromChunk(REPO, List.of(node(partition, PART, null)));
                server.deletePartitions(REPO, List.of(partition));
              }
              return null;
            }));
    // Bulk retrieval of the whole partition
    futures.add(
        executor.submit(
            () -> {
              start.await();
              for (int i = 0; i < rounds; i++) {
                List<SerializedClassifierInstance> nodes =
                    server.retrieve(REPO, List.of("p"), Integer.MAX_VALUE);
                assertEquals("p", nodes.get(0).getID());
              }
              return null;
            }));
    start.countDown();
    executor.shutdown();
    assertTrue(executor.awaitTermination(60, TimeUnit.SECONDS));
    for (Future<?> future : futures) {
      future.get();
    }

    for (List<DeltaEvent> threadEvents : receivedEvents) {
      assertNoErrorEvents(threadEvents);
    }
    ValidationResult consistency = server.checkConsistency();
    assertTrue(consistency.isSuccessful(), consistency.toString());
    assertEquals(List.of("p", "q"), server.listPartitionIDs(REPO));

    // Each thread added children in every round and deleted those added in the even rounds
    Set<String> expectedChildren = new HashSet<>();
    expectedChildren.add("g1");
    for (int t = 0; t < deltaThreads; t++) {
      for (int i = 1; i < rounds; i += 2) {
        expectedChildren.add("t" + t + "-" + i);
      }
    }
    assertEquals(
        expectedChildren,
        new HashSet<>(server.retrieve(REPO, List.of("c1"), 0).get(0).getContainmentValues(CH)));
    int last = rounds - 1;
    assertEquals(
        List.of("b" + last + "-a", "b" + last + "-b"),
        server.retrieve(REPO, List.of("c2"), 0).get(0).getContainmentValues(CH));

    // The classifier index lists exactly the stored nodes
    Set<String> stored =
        server.retrieve(REPO, List.of("p", "q"), Integer.MAX_VALUE).stream()
            .map(SerializedClassifierInstance::getID)
            .collect(Collectors.toSet());
    Set<String> indexed = new HashSet<>();
    int indexedCount = 0;
    for (ClassifierResult result : server.nodesByClassifier(REPO).values()) {
      indexed.addAll(result.getIds());
      indexedCount += result.getSize();
    }
    assertEquals(stored, indexed);
    assertEquals(stored.size(), indexedCount);
  }
}
