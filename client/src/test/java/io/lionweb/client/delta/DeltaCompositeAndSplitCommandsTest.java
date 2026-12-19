package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.ClassifierKey;
import io.lionweb.client.api.ClassifierResult;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.CompositeCommand;
import io.lionweb.client.delta.messages.commands.ContinuedCommand;
import io.lionweb.client.delta.messages.commands.children.AddChild;
import io.lionweb.client.delta.messages.commands.children.DeleteChild;
import io.lionweb.client.delta.messages.commands.children.MoveChildFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.commands.partitions.AddPartition;
import io.lionweb.client.delta.messages.commands.partitions.DeletePartition;
import io.lionweb.client.delta.messages.commands.properties.AddProperty;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.commands.references.DeleteReference;
import io.lionweb.client.delta.messages.events.CompositeEvent;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.children.ChildAdded;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.queries.ErrorResponse;
import io.lionweb.client.delta.messages.queries.GetAvailableIdsRequest;
import io.lionweb.client.delta.messages.queries.GetAvailableIdsResponse;
import io.lionweb.client.delta.messages.queries.ListPartitionsRequest;
import io.lionweb.client.delta.messages.queries.ListPartitionsResponse;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToChangingPartitionsRequest;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsRequest;
import io.lionweb.client.inmemory.InMemoryServer;
import io.lionweb.language.Language;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedReferenceValue;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests the composite commands, the split commands with their continued chunks and the
 * miscellaneous queries (ListPartitions with depth limit, GetAvailableIds) of the in-memory
 * repository.
 */
public class DeltaCompositeAndSplitCommandsTest extends AbstractDeltaProtocolTest {

  private static final String REPO = "MyRepo";
  private static final MetaPointer PART = MetaPointer.get("cs-lang", "1", "Part");
  private static final MetaPointer ITEM = MetaPointer.get("cs-lang", "1", "Item");
  private static final MetaPointer OTHER_ITEM = MetaPointer.get("cs-lang", "1", "OtherItem");
  private static final MetaPointer NOTE = MetaPointer.get("cs-lang", "1", "Note");
  private static final MetaPointer CH = MetaPointer.get("cs-lang", "1", "children");
  private static final MetaPointer REF = MetaPointer.get("cs-lang", "1", "ref");
  private static final MetaPointer NAME = MetaPointer.get("cs-lang", "1", "name");

  private InMemoryServer server;
  private DeltaChannel channel;
  private String participationId;
  private final List<DeltaEvent> events = new ArrayList<>();

  /** A participation subscribed to p, one subscribed to q, one not subscribed at all. */
  private final List<DeltaEvent> pEvents = new ArrayList<>();

  private final List<DeltaEvent> qEvents = new ArrayList<>();
  private final List<DeltaEvent> noEvents = new ArrayList<>();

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
    DeltaChannel pChannel = prepareChannel(server);
    signOn(pChannel, pEvents);
    pChannel.sendQuery(queryId -> new SubscribeToPartitionContentsRequest(queryId, "p"));
    DeltaChannel qChannel = prepareChannel(server);
    signOn(qChannel, qEvents);
    qChannel.sendQuery(queryId -> new SubscribeToPartitionContentsRequest(queryId, "q"));
    signOn(prepareChannel(server), noEvents);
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

  private void send(Function<String, DeltaCommand> commandProducer) {
    channel.sendCommand(participationId, commandProducer);
  }

  private static CompositeCommand composite(String id, DeltaCommand... parts) {
    return new CompositeCommand(id, new ArrayList<>(Arrays.asList(parts)));
  }

  /** The whole content of the repository, as text, with the classifier index. */
  private String snapshot() {
    List<String> partitions = server.listPartitionIDs(REPO);
    String nodes =
        server.retrieve(REPO, partitions, Integer.MAX_VALUE).stream()
            .map(SerializedClassifierInstance::toString)
            .collect(Collectors.joining("\n"));
    Map<String, Set<String>> index = new TreeMap<>();
    for (Map.Entry<ClassifierKey, ClassifierResult> entry :
        server.nodesByClassifier(REPO).entrySet()) {
      index.put(entry.getKey().toString(), new TreeSet<>(entry.getValue().getIds()));
    }
    return partitions + "\n" + nodes + "\n" + index;
  }

  private void assertConsistent() {
    assertTrue(server.checkConsistency().isSuccessful(), server.checkConsistency().toString());
  }

  private static int seq(DeltaEvent event) {
    return ((BaseDeltaEvent<?>) event).sequenceNumber;
  }

  //
  // Composite commands
  //

  @Test
  public void compositeCommandProducesOneCompositeEventPerParticipation() {
    send(
        id ->
            composite(
                id,
                new AddProperty(id + "-1", "c1", NAME, "first"),
                new AddChild(id + "-2", "q", chunk(node("n", ITEM, "q")), CH, 0),
                new ChangeProperty(id + "-3", "c1", NAME, "second")));
    assertConsistent();
    assertEquals("second", server.retrieve(REPO, List.of("c1"), 0).get(0).getPropertyValue(NAME));

    // The sender receives all the parts, numbered after the composite event
    assertEquals(1, events.size(), events.toString());
    CompositeEvent all = assertInstanceOf(CompositeEvent.class, events.get(0));
    assertEquals(1, all.sequenceNumber);
    assertEquals(3, all.parts.size());
    assertInstanceOf(PropertyAdded.class, all.parts.get(0));
    assertInstanceOf(ChildAdded.class, all.parts.get(1));
    assertInstanceOf(PropertyChanged.class, all.parts.get(2));
    assertEquals(Arrays.asList(2, 3, 4), sequenceNumbers(all.parts));
    // The composite event mentions the composite command, the parts mention the parts
    assertEquals(1, all.originCommands.size());
    String compositeId = all.originCommands.get(0).commandId;
    assertEquals(participationId, all.originCommands.get(0).participationId);
    assertEquals(compositeId + "-1", all.parts.get(0).originCommands.get(0).commandId);
    assertEquals(compositeId + "-2", all.parts.get(1).originCommands.get(0).commandId);

    // The others receive only the parts concerning the partitions they are subscribed to
    CompositeEvent ofP = assertInstanceOf(CompositeEvent.class, pEvents.get(0));
    assertEquals(1, pEvents.size());
    assertEquals(2, ofP.parts.size());
    assertInstanceOf(PropertyAdded.class, ofP.parts.get(0));
    assertInstanceOf(PropertyChanged.class, ofP.parts.get(1));
    assertEquals(Arrays.asList(2, 3), sequenceNumbers(ofP.parts));
    CompositeEvent ofQ = assertInstanceOf(CompositeEvent.class, qEvents.get(0));
    assertEquals(1, ofQ.parts.size());
    assertInstanceOf(ChildAdded.class, ofQ.parts.get(0));
    // No empty composite event
    assertTrue(noEvents.isEmpty());

    // The following events continue the sequences
    send(id -> new ChangeProperty(id, "c1", NAME, "third"));
    assertEquals(5, seq(events.get(1)));
    assertEquals(4, seq(pEvents.get(1)));
  }

  private static List<Integer> sequenceNumbers(List<BaseDeltaEvent<?>> parts) {
    return parts.stream().map(e -> e.sequenceNumber).collect(Collectors.toList());
  }

  @Test
  public void rejectedPartUndoesThePreviousParts() {
    String before = snapshot();
    send(
        id ->
            composite(
                id,
                new DeleteChild(id + "-1", "p", CH, 0, "c1"),
                new AddProperty(id + "-2", "c2", NAME, "x"),
                new DeleteReference(id + "-3", "c2", REF, 0, "c1", "c1"),
                new MoveChildFromContainmentInOtherParent(id + "-4", "q", CH, 0, "p", CH, 0, "c2"),
                new ChangeClassifier(id + "-5", "c2", OTHER_ITEM),
                new AddPartition(id + "-6", chunk(node("r", PART, null))),
                new DeletePartition(id + "-7", "q"),
                new AddChild(id + "-8", "r", chunk(node("n", ITEM, "r")), CH, 0),
                // Rejected: index out of range
                new AddChild(id + "-9", "p", chunk(node("m", ITEM, "p")), CH, 5)));
    assertEquals(before, snapshot());
    assertConsistent();

    assertEquals(1, events.size(), events.toString());
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, events.get(0));
    assertEquals(StandardErrorCode.INDEX_OUT_OF_RANGE.code, error.errorCode);
    String compositeId = error.originCommands.get(0).commandId;
    assertTrue(error.message.contains(compositeId + "-9"), error.message);
    assertTrue(pEvents.isEmpty());
    assertTrue(qEvents.isEmpty());

    // The subscriptions were not changed: q still has its subscriber
    send(id -> new AddProperty(id, "q", NAME, "named"));
    assertEquals(1, qEvents.size());
  }

  @Test
  public void nestedCompositeCommandsProduceNestedCompositeEvents() {
    send(
        id ->
            composite(
                id,
                new AddProperty(id + "-1", "c1", NAME, "a"),
                composite(id + "-2", new AddProperty(id + "-2-1", "c2", NAME, "b")),
                new AddProperty(id + "-3", "q", NAME, "c")));
    CompositeEvent all = assertInstanceOf(CompositeEvent.class, events.get(0));
    assertEquals(3, all.parts.size());
    CompositeEvent nested = assertInstanceOf(CompositeEvent.class, all.parts.get(1));
    assertEquals(1, all.sequenceNumber);
    assertEquals(2, all.parts.get(0).sequenceNumber);
    assertEquals(3, nested.sequenceNumber);
    assertEquals(4, nested.parts.get(0).sequenceNumber);
    assertEquals(5, all.parts.get(2).sequenceNumber);
    assertEquals(
        all.originCommands.get(0).commandId + "-2", nested.originCommands.get(0).commandId);

    // q's subscriber receives no nested composite: it concerns p only
    CompositeEvent ofQ = assertInstanceOf(CompositeEvent.class, qEvents.get(0));
    assertEquals(1, ofQ.parts.size());
    assertInstanceOf(PropertyAdded.class, ofQ.parts.get(0));

    // A rejected nested part rejects the whole composite command
    String before = snapshot();
    events.clear();
    send(
        id ->
            composite(
                id,
                new ChangeProperty(id + "-1", "c1", NAME, "changed"),
                composite(id + "-2", new AddProperty(id + "-2-1", "unknown", NAME, "b"))));
    assertEquals(before, snapshot());
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, events.get(0));
    assertEquals(StandardErrorCode.UNKNOWN_NODE.code, error.errorCode);
  }

  @Test
  public void compositeCommandsCannotContainSplitCommands() {
    String before = snapshot();
    AddChild split = new AddChild("cmd-x", "p", chunk(node("n", ITEM, "p")), CH, 0);
    split.setSplit(true);
    send(id -> composite(id, new AddProperty(id + "-1", "c1", NAME, "a"), split));
    send(
        id ->
            composite(
                id,
                new AddProperty(id + "-1", "c1", NAME, "a"),
                new ContinuedCommand("cmd-x", chunk(node("m", ITEM, "n")), true, 1)));
    assertEquals(before, snapshot());
    assertEquals(2, events.size());
    for (DeltaEvent event : events) {
      assertEquals(
          StandardErrorCode.COMPOSITE_COMMAND_CONTAINS_SPLITTABLE.code,
          assertInstanceOf(ErrorEvent.class, event).errorCode);
    }
  }

  @Test
  public void partitionsCreatedByACompositeCommandAreRoutedInOrder() {
    List<DeltaEvent> followerEvents = new ArrayList<>();
    DeltaChannel followerChannel = prepareChannel(server);
    signOn(followerChannel, followerEvents);
    followerChannel.sendQuery(
        queryId -> new SubscribeToChangingPartitionsRequest(queryId, true, false));

    send(
        id ->
            composite(
                id,
                new AddPartition(id + "-1", chunk(node("r", PART, null))),
                new AddChild(id + "-2", "r", chunk(node("n", ITEM, "r")), CH, 0)));
    assertConsistent();
    CompositeEvent event = assertInstanceOf(CompositeEvent.class, followerEvents.get(0));
    assertEquals(2, event.parts.size());
    assertInstanceOf(PartitionAdded.class, event.parts.get(0));
    // Subscribed to r by the first part, it receives the second one
    ChildAdded childAdded = assertInstanceOf(ChildAdded.class, event.parts.get(1));
    assertEquals("r", childAdded.parent);

    // The chunk of the events is the one at the time of the part
    send(
        id ->
            composite(
                id,
                new AddChild(id + "-1", "r", chunk(node("o", ITEM, "r")), CH, 1),
                new AddChild(id + "-2", "o", chunk(node("o1", ITEM, "o")), CH, 0)));
    CompositeEvent second = assertInstanceOf(CompositeEvent.class, followerEvents.get(1));
    ChildAdded first = assertInstanceOf(ChildAdded.class, second.parts.get(0));
    assertTrue(first.newChild.getClassifierInstances().get(0).getChildren().isEmpty());
  }

  @Test
  public void deltaClientAppliesCompositeEvents() {
    Language language = new Language("Language A", "lang-a", "lang-a-key");
    server.createPartition(REPO, language, serialization());
    DeltaClient monitoring = new DeltaClient(prepareChannel(server), "monitoring", REPOSITORY_ID);
    monitoring.sendSignOnRequest();
    monitoring.monitorPartition(language);

    DeltaClient sender = new DeltaClient(prepareChannel(server), "sender", REPOSITORY_ID);
    sender.sendSignOnRequest();
    MetaPointer nameProperty = language.getClassifier().getPropertyByName("name").toMetaPointer();
    MetaPointer versionProperty =
        language.getClassifier().getPropertyByName("version").toMetaPointer();
    sender.sendCompositeCommand(
        Arrays.asList(
            id -> new ChangeProperty(id, "lang-a", nameProperty, "Renamed"),
            id -> new AddProperty(id, "lang-a", versionProperty, "2")));
    assertEquals("Renamed", language.getName());
    assertEquals("2", language.getVersion());
  }

  //
  // Split commands
  //

  private AddChild splitAddChild(String id) {
    SerializedClassifierInstance n = node("n", ITEM, "q", "n1");
    AddChild command = new AddChild(id, "q", chunk(n), CH, 0);
    command.setSplit(true);
    return command;
  }

  @Test
  public void splitCommandIsExecutedOnceComplete() {
    String before = snapshot();
    String[] splitId = new String[1];
    send(
        id -> {
          splitId[0] = id;
          return splitAddChild(id);
        });
    channel.sendCommand(
        participationId,
        ignored -> new ContinuedCommand(splitId[0], chunk(node("n1", ITEM, "n", "n2")), false, 1));
    assertEquals(before, snapshot());
    assertTrue(events.isEmpty());

    channel.sendCommand(
        participationId,
        ignored -> new ContinuedCommand(splitId[0], chunk(node("n2", ITEM, "n1")), true, 2));
    assertConsistent();
    assertEquals(1, events.size(), events.toString());
    ChildAdded added = assertInstanceOf(ChildAdded.class, events.get(0));
    assertFalse(added.isSplit());
    assertEquals(3, added.newChild.getClassifierInstances().size());
    assertEquals(splitId[0], added.originCommands.get(0).commandId);
    assertEquals(3, server.retrieve(REPO, List.of("n"), Integer.MAX_VALUE).size());
  }

  @Test
  public void splitCommandInterruptedByAnotherMessageIsDiscarded() {
    String before = snapshot();
    String[] splitId = new String[1];
    send(
        id -> {
          splitId[0] = id;
          return splitAddChild(id);
        });
    // The incomplete split command is not executed
    assertEquals(before, snapshot());
    // Another command interrupts it, and is executed
    send(id -> new AddProperty(id, "c1", NAME, "x"));
    assertEquals(2, events.size(), events.toString());
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, events.get(0));
    assertEquals(StandardErrorCode.INTERRUPTED_CONTINUED_CHUNK.code, error.errorCode);
    assertEquals(splitId[0], error.originCommands.get(0).commandId);
    assertInstanceOf(PropertyAdded.class, events.get(1));
    String afterInterruption = snapshot();

    // The continued chunk has no split command any more
    channel.sendCommand(
        participationId,
        ignored -> new ContinuedCommand(splitId[0], chunk(node("n1", ITEM, "n")), true, 1));
    assertEquals(
        StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE.code,
        assertInstanceOf(ErrorEvent.class, events.get(2)).errorCode);
    assertEquals(afterInterruption, snapshot());

    // A query interrupts it too
    events.clear();
    send(this::splitAddChild);
    channel.sendQuery(ListPartitionsRequest::new);
    assertEquals(
        StandardErrorCode.INTERRUPTED_CONTINUED_CHUNK.code,
        assertInstanceOf(ErrorEvent.class, events.get(0)).errorCode);
    assertEquals(1, server.retrieve(REPO, List.of("q"), 1).size());
    assertConsistent();
  }

  @Test
  public void invalidContinuedCommands() {
    String[] splitId = new String[1];
    send(
        id -> {
          splitId[0] = id;
          return splitAddChild(id);
        });
    // Another command id
    channel.sendCommand(
        participationId,
        ignored -> new ContinuedCommand("other", chunk(node("n1", ITEM, "n")), true, 1));
    assertEquals(
        StandardErrorCode.UNKNOWN_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK.code,
        assertInstanceOf(ErrorEvent.class, events.get(0)).errorCode);
    // A duplicate chunk is rejected, the split command is still pending
    channel.sendCommand(
        participationId,
        ignored -> new ContinuedCommand(splitId[0], chunk(node("n1", ITEM, "n")), false, 1));
    channel.sendCommand(
        participationId,
        ignored -> new ContinuedCommand(splitId[0], new SerializationChunk(), false, 1));
    assertEquals(
        StandardErrorCode.DUPLICATE_CONTINUED_CHUNK.code,
        assertInstanceOf(ErrorEvent.class, events.get(1)).errorCode);
    // A gap in the numbers discards the split command
    channel.sendCommand(
        participationId,
        ignored -> new ContinuedCommand(splitId[0], new SerializationChunk(), true, 3));
    assertEquals(
        StandardErrorCode.INVALID_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK.code,
        assertInstanceOf(ErrorEvent.class, events.get(2)).errorCode);
    assertEquals(3, events.size());
    assertTrue(server.retrieve(REPO, List.of("q"), 1).size() == 1);
  }

  //
  // Miscellaneous queries
  //

  @Test
  public void listPartitionsHonoursTheDepthLimit() {
    ListPartitionsResponse partitionsOnly =
        (ListPartitionsResponse) channel.sendQuery(ListPartitionsRequest::new);
    assertEquals(Set.of("p", "q"), ids(partitionsOnly.partitions));

    ListPartitionsResponse depth1 =
        (ListPartitionsResponse)
            channel.sendQuery(queryId -> new ListPartitionsRequest(queryId, 1));
    assertEquals(Set.of("p", "q", "c1", "c2"), ids(depth1.partitions));

    ListPartitionsResponse depth2 =
        (ListPartitionsResponse)
            channel.sendQuery(queryId -> new ListPartitionsRequest(queryId, 2));
    assertEquals(Set.of("p", "q", "c1", "c2", "g1", "a1"), ids(depth2.partitions));

    ErrorResponse error =
        assertInstanceOf(
            ErrorResponse.class,
            channel.sendQuery(
                queryId -> {
                  ListPartitionsRequest request = new ListPartitionsRequest(queryId);
                  request.depthLimit = -1;
                  return request;
                }));
    assertEquals(StandardErrorCode.INVALID_DEPTH_LIMIT.code, error.errorCode);
  }

  private static Set<String> ids(SerializationChunk chunk) {
    return chunk.getClassifierInstances().stream()
        .map(SerializedClassifierInstance::getID)
        .collect(Collectors.toSet());
  }

  @Test
  public void getAvailableIdsReturnsUnusedIds() {
    // An id which the repository would hand out first is taken
    send(id -> new AddChild(id, "q", chunk(node("id-1", ITEM, "q")), CH, 0));
    GetAvailableIdsResponse first =
        (GetAvailableIdsResponse)
            channel.sendQuery(queryId -> new GetAvailableIdsRequest(queryId, 3));
    GetAvailableIdsResponse second =
        (GetAvailableIdsResponse)
            channel.sendQuery(queryId -> new GetAvailableIdsRequest(queryId, 2));
    assertEquals(3, first.getIds().length);
    assertEquals(2, second.getIds().length);
    Set<String> all = new HashSet<>(Arrays.asList(first.getIds()));
    all.addAll(Arrays.asList(second.getIds()));
    assertEquals(5, all.size());
    assertFalse(all.contains("id-1"));
    for (String id : all) {
      assertFalse(server.retrieveReportingUnknown(REPO, List.of(id), 0).getUnknownIds().isEmpty());
    }

    // It requires a participation
    ErrorResponse error =
        assertInstanceOf(
            ErrorResponse.class,
            prepareChannel(server).sendQuery(queryId -> new GetAvailableIdsRequest(queryId, 1)));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
  }
}
