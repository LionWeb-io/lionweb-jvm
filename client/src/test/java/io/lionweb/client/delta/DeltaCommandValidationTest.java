package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import io.lionweb.LionWebVersion;
import io.lionweb.client.delta.messages.AdditionalInfo;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.CompositeCommand;
import io.lionweb.client.delta.messages.commands.annotations.DeleteAnnotation;
import io.lionweb.client.delta.messages.commands.annotations.MoveAnnotationFromOtherParent;
import io.lionweb.client.delta.messages.commands.annotations.MoveAnnotationInSameParent;
import io.lionweb.client.delta.messages.commands.annotations.ReplaceAnnotation;
import io.lionweb.client.delta.messages.commands.children.AddChild;
import io.lionweb.client.delta.messages.commands.children.DeleteChild;
import io.lionweb.client.delta.messages.commands.children.MoveAndReplaceChildFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.commands.children.MoveChildFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.commands.children.MoveChildFromOtherContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.children.MoveChildInSameContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.children.ReplaceChild;
import io.lionweb.client.delta.messages.commands.partitions.AddPartition;
import io.lionweb.client.delta.messages.commands.properties.AddProperty;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.commands.properties.DeleteProperty;
import io.lionweb.client.delta.messages.commands.references.AddReference;
import io.lionweb.client.delta.messages.commands.references.ChangeReference;
import io.lionweb.client.delta.messages.commands.references.DeleteReference;
import io.lionweb.client.delta.messages.events.CompositeEvent;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.NoOp;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsRequest;
import io.lionweb.client.inmemory.InMemoryServer;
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
 * Tests the validation of the delta commands by the in-memory repository (each error code of
 * section 5.4 of the specification it reports), the {@link NoOp} events answering the commands
 * which change nothing, and the distribution of the additional infos of the commands to the events.
 */
public class DeltaCommandValidationTest extends AbstractDeltaProtocolTest {

  private static final MetaPointer PART = MetaPointer.get("v-lang", "1", "Part");
  private static final MetaPointer ITEM = MetaPointer.get("v-lang", "1", "Item");
  private static final MetaPointer OTHER_ITEM = MetaPointer.get("v-lang", "1", "OtherItem");
  private static final MetaPointer NOTE = MetaPointer.get("v-lang", "1", "Note");
  private static final MetaPointer CH = MetaPointer.get("v-lang", "1", "children");
  private static final MetaPointer OTHER = MetaPointer.get("v-lang", "1", "other");
  private static final MetaPointer REF = MetaPointer.get("v-lang", "1", "ref");
  private static final MetaPointer NAME = MetaPointer.get("v-lang", "1", "name");

  private InMemoryServer server;
  private DeltaChannel channel;
  private String participationId;
  private final List<DeltaEvent> events = new ArrayList<>();

  /** Another participation, subscribed to p. */
  private final List<DeltaEvent> observerEvents = new ArrayList<>();

  /**
   * Prepares partition p, with p.children = [c1, c2], p.other = [], c1.children = [g1], c1
   * annotations = [a1], c1.name = "first", c2.ref = [c1], and the empty partition q.
   */
  @BeforeEach
  public void prepare() {
    server = createServerWithRepository();
    server.createPartitionFromChunk(
        REPOSITORY_ID, List.of(node("p", PART, null), node("q", PART, null)));
    SerializedClassifierInstance p = node("p", PART, null, "c1", "c2");
    p.unsafeAppendContainmentValue(OTHER, new ArrayList<>());
    SerializedClassifierInstance c1 = node("c1", ITEM, "p", "g1");
    c1.addAnnotation("a1");
    c1.setPropertyValue(NAME, "first");
    SerializedClassifierInstance c2 = node("c2", ITEM, "p");
    c2.addReferenceValue(REF, new SerializedReferenceValue.Entry("c1", "c1"));
    server.store(REPOSITORY_ID, List.of(p, c1, node("g1", ITEM, "c1"), node("a1", NOTE, "c1"), c2));
    channel = prepareChannel(server);
    participationId = signOn(channel, "client", events);
    DeltaChannel observerChannel = prepareChannel(server);
    signOn(observerChannel, "observer", observerEvents);
    observerChannel.sendQuery(queryId -> new SubscribeToPartitionContentsRequest(queryId, "p"));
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

  private static String signOn(DeltaChannel channel, String clientId, List<DeltaEvent> received) {
    String participation =
        ((SignOnResponse)
                channel.sendQuery(
                    queryId ->
                        new SignOnRequest(
                            queryId, DeltaProtocolVersion.v2026_1, clientId, REPOSITORY_ID)))
            .participationId;
    channel.registerEventReceiver(
        new DeltaEventReceiver() {
          @Override
          public void receiveEvent(@NotNull DeltaEvent event) {
            received.add(event);
          }

          @Override
          public @NotNull String getParticipationId() {
            return participation;
          }
        });
    return participation;
  }

  private String send(Function<String, DeltaCommand> commandProducer) {
    String[] commandId = new String[1];
    channel.sendCommand(
        participationId,
        id -> {
          commandId[0] = id;
          return commandProducer.apply(id);
        });
    return commandId[0];
  }

  private String snapshot() {
    List<String> partitions = server.listPartitionIDs(REPOSITORY_ID);
    return partitions
        + "\n"
        + server.retrieve(REPOSITORY_ID, partitions, Integer.MAX_VALUE).stream()
            .map(SerializedClassifierInstance::toString)
            .collect(Collectors.joining("\n"));
  }

  /**
   * Sends the command and checks that it is rejected with the given error code, attributed to the
   * command, sent only to the sender, and that the repository is unchanged.
   *
   * @return the error event
   */
  private ErrorEvent assertRejected(
      StandardErrorCode errorCode, Function<String, DeltaCommand> commandProducer) {
    String before = snapshot();
    events.clear();
    observerEvents.clear();
    String commandId = send(commandProducer);
    assertEquals(1, events.size(), "Events received: " + events);
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, events.get(0));
    assertEquals(errorCode.code, error.errorCode, error.message);
    assertEquals(1, error.originCommands.size());
    assertEquals(participationId, error.originCommands.get(0).participationId);
    assertEquals(commandId, error.originCommands.get(0).commandId);
    assertEquals(List.of(), observerEvents);
    assertEquals(before, snapshot());
    assertTrue(server.checkConsistency().isSuccessful(), server.checkConsistency().toString());
    return error;
  }

  /** The data of the additional info of kind errorCode describing the error. */
  private static JsonObject errorData(ErrorEvent error) {
    List<AdditionalInfo> infos =
        error.additionalInfos.stream()
            .filter(info -> info.kind.equals(error.errorCode))
            .collect(Collectors.toList());
    assertEquals(1, infos.size(), "Additional infos: " + error.additionalInfos);
    assertFalse(infos.get(0).distribute);
    assertEquals(error.message, infos.get(0).message);
    return infos.get(0).data.getAsJsonObject();
  }

  /**
   * Sends the command and checks that it is answered with a NoOp event, attributed to the command
   * and sent only to the sender, and that the repository is unchanged.
   */
  private NoOp assertNoOp(Function<String, DeltaCommand> commandProducer) {
    String before = snapshot();
    events.clear();
    observerEvents.clear();
    String commandId = send(commandProducer);
    assertEquals(1, events.size(), "Events received: " + events);
    NoOp noOp = assertInstanceOf(NoOp.class, events.get(0));
    assertEquals(List.of(new CommandSource(participationId, commandId)), noOp.originCommands);
    assertEquals(List.of(), observerEvents);
    assertEquals(before, snapshot());
    return noOp;
  }

  //
  // Generic errors
  //

  @Test
  public void unknownNode() {
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.UNKNOWN_NODE, id -> new ChangeProperty(id, "missing", NAME, "x"));
    JsonObject data = errorData(error);
    assertEquals("missing", data.get("node").getAsString());
    assertEquals("node", data.get("parameter").getAsString());
  }

  @Test
  public void unknownMovedChild() {
    assertRejected(
        StandardErrorCode.UNKNOWN_NODE,
        id -> new MoveChildInSameContainmentInSameParent(id, 1, "missing", "p", CH, 0));
  }

  @Test
  public void parentMismatchOnDelete() {
    // g1 is a child of c1, not of p
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.PARENT_MISMATCH, id -> new DeleteChild(id, "p", CH, 0, "g1"));
    JsonObject data = errorData(error);
    assertEquals("p", data.get("parent").getAsString());
    assertEquals("g1", data.get("child").getAsString());
    assertEquals("c1", data.get("actualParent").getAsString());
    assertEquals("parent", data.get("parentParameter").getAsString());
    assertEquals("deletedChild", data.get("childParameter").getAsString());
  }

  @Test
  public void parentMismatchOnReplaceAndMove() {
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH,
        id -> new ReplaceChild(id, chunk(node("n", ITEM, "p")), "p", CH, 0, "g1"));
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH,
        id -> new MoveChildInSameContainmentInSameParent(id, 1, "g1", "p", CH, 0));
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH,
        id -> new MoveChildFromOtherContainmentInSameParent(id, OTHER, 0, "g1", "p", CH, 0));
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH, id -> new DeleteAnnotation(id, "c2", 0, "a1"));
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH,
        id -> new ReplaceAnnotation(id, chunk(node("n", NOTE, "c2")), "c2", 0, "a1"));
    assertRejected(
        StandardErrorCode.PARENT_MISMATCH,
        id -> new MoveAnnotationInSameParent(id, 1, "a1", "c2", 0));
  }

  @Test
  public void indexOutOfRange() {
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.INDEX_OUT_OF_RANGE,
            id -> new AddChild(id, "p", chunk(node("n", ITEM, "p")), CH, 3));
    JsonObject data = errorData(error);
    assertEquals("p", data.get("parent").getAsString());
    assertEquals("2", data.get("size").getAsString());
    assertEquals("3", data.get("index").getAsString());
    assertEquals("index", data.get("parameter").getAsString());
    JsonObject feature =
        com.google.gson.JsonParser.parseString(data.get("feature").getAsString()).getAsJsonObject();
    assertEquals("children", feature.get("key").getAsString());
    assertEquals("v-lang", feature.get("language").getAsString());
    assertEquals("1", feature.get("version").getAsString());
  }

  //
  // Chunk and create node errors
  //

  @Test
  public void invalidAnchorNode() {
    assertRejected(
        StandardErrorCode.INVALID_ANCHOR_NODE,
        id -> new AddChild(id, "p", chunk(node("n", ITEM, "p"), node("m", ITEM, "p")), CH, 0));
    // The anchor of a new partition must not have a parent
    assertRejected(
        StandardErrorCode.INVALID_ANCHOR_NODE,
        id -> new AddPartition(id, chunk(node("r", PART, "p"))));
  }

  @Test
  public void duplicateNodeId() {
    assertRejected(
        StandardErrorCode.DUPLICATE_NODE_ID,
        id ->
            new AddChild(
                id,
                "p",
                chunk(node("n", ITEM, "p", "m"), node("m", ITEM, "n"), node("m", ITEM, "n")),
                CH,
                0));
  }

  @Test
  public void parentContainmentMismatch() {
    assertRejected(
        StandardErrorCode.PARENT_CONTAINMENT_MISMATCH,
        id ->
            new AddChild(id, "p", chunk(node("n", ITEM, "p", "m"), node("m", ITEM, "c2")), CH, 0));
  }

  @Test
  public void circularContainmentInChunk() {
    assertRejected(
        StandardErrorCode.CIRCULAR_CONTAINMENT,
        id ->
            new AddChild(
                id, "p", chunk(node("n", ITEM, "m", "m"), node("m", ITEM, "n", "n")), CH, 0));
  }

  @Test
  public void nodeAlreadyExists() {
    assertRejected(
        StandardErrorCode.NODE_ALREADY_EXISTS,
        id -> new AddChild(id, "p", chunk(node("g1", ITEM, "p")), CH, 0));
  }

  //
  // Move errors
  //

  @Test
  public void circularContainmentOnMove() {
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.CIRCULAR_CONTAINMENT,
            id -> new MoveChildFromContainmentInOtherParent(id, "g1", CH, 0, "p", CH, 0, "c1"));
    assertEquals("c1,g1", errorData(error).get("cycle").getAsString());
    assertRejected(
        StandardErrorCode.CIRCULAR_CONTAINMENT,
        id -> new MoveAnnotationFromOtherParent(id, "a1", 0, "a1", "c1", 0));
  }

  @Test
  public void oldAndNewParentIdentical() {
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.OLD_AND_NEW_PARENT_IDENTICAL,
            id -> new MoveChildFromContainmentInOtherParent(id, "p", OTHER, 0, "p", CH, 0, "c1"));
    assertEquals("p", errorData(error).get("parent").getAsString());
    assertRejected(
        StandardErrorCode.OLD_AND_NEW_PARENT_IDENTICAL,
        id ->
            new MoveAndReplaceChildFromContainmentInOtherParent(
                id, "p", CH, 1, "p", CH, 0, "c2", "c1"));
  }

  @Test
  public void oldAndNewContainmentIdentical() {
    assertRejected(
        StandardErrorCode.OLD_AND_NEW_CONTAINMENT_IDENTICAL,
        id -> new MoveChildFromOtherContainmentInSameParent(id, CH, 1, "c1", "p", CH, 0));
  }

  @Test
  public void invalidIndexOffset() {
    // An offset of 0 is invalid, as the specification says
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.INVALID_INDEX_OFFSET,
            id -> new MoveChildInSameContainmentInSameParent(id, 0, "c1", "p", CH, 0));
    JsonObject data = errorData(error);
    assertEquals("0", data.get("offset").getAsString());
    assertEquals("0", data.get("min").getAsString());
    assertEquals("1", data.get("max").getAsString());
    assertRejected(
        StandardErrorCode.INVALID_INDEX_OFFSET,
        id -> new MoveChildInSameContainmentInSameParent(id, 2, "c1", "p", CH, 0));
    assertRejected(
        StandardErrorCode.INVALID_INDEX_OFFSET,
        id -> new MoveAnnotationInSameParent(id, 0, "a1", "c1", 0));
  }

  //
  // Annotation and containment errors
  //

  @Test
  public void indexAnnotationMismatch() {
    SerializedClassifierInstance c1 = server.retrieve(REPOSITORY_ID, List.of("c1"), 0).get(0);
    assertEquals(List.of("a1"), c1.getAnnotations());
    // g1 is a child of c1, not an annotation
    assertRejected(
        StandardErrorCode.INDEX_ANNOTATION_MISMATCH, id -> new DeleteAnnotation(id, "c1", 0, "g1"));
  }

  @Test
  public void unknownContainment() {
    assertRejected(
        StandardErrorCode.UNKNOWN_CONTAINMENT,
        id -> new DeleteChild(id, "p", MetaPointer.get("v-lang", "1", "nope"), 0, "c1"));
  }

  @Test
  public void indexChildMismatch() {
    assertRejected(
        StandardErrorCode.INDEX_CHILD_MISMATCH, id -> new DeleteChild(id, "p", CH, 1, "c1"));
  }

  //
  // Reference errors
  //

  @Test
  public void referenceNotSet() {
    assertRejected(
        StandardErrorCode.REFERENCE_NOT_SET,
        id -> new ChangeReference(id, "c1", REF, 0, "c1", "c1", "g1", "g1"));
    assertRejected(
        StandardErrorCode.REFERENCE_NOT_SET,
        id -> new DeleteReference(id, "c1", REF, 0, "c1", "c1"));
  }

  @Test
  public void indexReferenceMismatch() {
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.INDEX_REFERENCE_MISMATCH,
            id -> new ChangeReference(id, "c2", REF, 0, "g1", "g1", "c2", "c2"));
    JsonObject data = errorData(error);
    assertEquals("g1", data.get("target").getAsString());
    assertEquals("c1", data.get("actualTarget").getAsString());
    assertRejected(
        StandardErrorCode.INDEX_REFERENCE_MISMATCH,
        id -> new DeleteReference(id, "c2", REF, 0, "c1", "other"));
  }

  @Test
  public void undefinedReferenceTarget() {
    assertRejected(
        StandardErrorCode.UNDEFINED_REFERENCE_TARGET,
        id -> new AddReference(id, "c2", REF, 1, null, null));
    assertRejected(
        StandardErrorCode.UNDEFINED_REFERENCE_TARGET,
        id -> new ChangeReference(id, "c2", REF, 0, "c1", "c1", null, null));
  }

  //
  // Property errors
  //

  @Test
  public void propertyAlreadySet() {
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.PROPERTY_ALREADY_SET, id -> new AddProperty(id, "c1", NAME, "x"));
    assertEquals("first", errorData(error).get("value").getAsString());
  }

  @Test
  public void propertyNotSet() {
    assertRejected(
        StandardErrorCode.PROPERTY_NOT_SET, id -> new ChangeProperty(id, "c2", NAME, "x"));
    assertRejected(StandardErrorCode.PROPERTY_NOT_SET, id -> new DeleteProperty(id, "c2", NAME));
  }

  //
  // Composite commands
  //

  @Test
  public void aRejectedPartRejectsTheCompositeCommandWithItsErrorCode() {
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.PROPERTY_NOT_SET,
            id ->
                new CompositeCommand(
                    id,
                    List.of(
                        new ChangeProperty(id + "-1", "c1", NAME, "changed"),
                        new ChangeProperty(id + "-2", "c2", NAME, "x"))));
    assertEquals("c2", errorData(error).get("parent").getAsString());
  }

  //
  // NoOp
  //

  @Test
  public void changePropertyToTheSameValueIsANoOp() {
    assertNoOp(id -> new ChangeProperty(id, "c1", NAME, "first"));
  }

  @Test
  public void changeReferenceToTheSameTargetIsANoOp() {
    assertNoOp(id -> new ChangeReference(id, "c2", REF, 0, "c1", "c1", "c1", "c1"));
  }

  @Test
  public void changeClassifierToTheSameClassifierIsANoOp() {
    assertNoOp(id -> new ChangeClassifier(id, "c1", ITEM));
  }

  @Test
  public void anEmptyCompositeCommandIsANoOp() {
    assertNoOp(id -> new CompositeCommand(id, List.of()));
  }

  @Test
  public void noOpPartsAreSentOnlyToTheSender() {
    events.clear();
    observerEvents.clear();
    String commandId =
        send(
            id ->
                new CompositeCommand(
                    id,
                    List.of(
                        new ChangeProperty(id + "-1", "c1", NAME, "first"),
                        new ChangeProperty(id + "-2", "c1", NAME, "second"))));
    CompositeEvent sent = assertInstanceOf(CompositeEvent.class, events.get(0));
    assertEquals(2, sent.parts.size());
    NoOp noOp = assertInstanceOf(NoOp.class, sent.parts.get(0));
    assertEquals(
        List.of(new CommandSource(participationId, commandId + "-1")), noOp.originCommands);
    assertInstanceOf(PropertyChanged.class, sent.parts.get(1));
    CompositeEvent observed = assertInstanceOf(CompositeEvent.class, observerEvents.get(0));
    assertEquals(1, observed.parts.size());
    assertInstanceOf(PropertyChanged.class, observed.parts.get(0));
  }

  @Test
  public void noOpTakesASequenceNumber() {
    events.clear();
    send(id -> new ChangeProperty(id, "c1", NAME, "first"));
    send(id -> new ChangeProperty(id, "c1", NAME, "second"));
    send(id -> new ChangeProperty(id, "c2", NAME, "x"));
    assertEquals(
        List.of(NoOp.class, PropertyChanged.class, ErrorEvent.class),
        events.stream().map(Object::getClass).collect(Collectors.toList()));
    List<Integer> sequenceNumbers =
        events.stream()
            .map(e -> ((BaseDeltaEvent<?>) e).sequenceNumber)
            .collect(Collectors.toList());
    int first = sequenceNumbers.get(0);
    assertEquals(List.of(first, first + 1, first + 2), sequenceNumbers);
  }

  //
  // Additional infos
  //

  private static AdditionalInfo info(String kind, boolean distribute) {
    JsonObject data = new JsonObject();
    data.addProperty("key", kind + "-value");
    return new AdditionalInfo(kind, distribute, kind + " message", data);
  }

  private static <T extends DeltaCommand> T withInfos(T command, AdditionalInfo... infos) {
    command.additionalInfos.addAll(Arrays.asList(infos));
    return command;
  }

  private static void assertDistributed(DeltaEvent event, String... kinds) {
    assertEquals(
        Arrays.asList(kinds),
        event.additionalInfos.stream().map(info -> info.kind).collect(Collectors.toList()),
        "Additional infos of " + event);
    for (AdditionalInfo info : event.additionalInfos) {
      // The flag is valid only in commands
      assertFalse(info.distribute);
      assertEquals(info.kind + " message", info.message);
      assertEquals(info.kind + "-value", info.data.getAsJsonObject().get("key").getAsString());
    }
  }

  @Test
  public void distributedAdditionalInfosAreCopiedToTheEventsOfAllParticipations() {
    events.clear();
    observerEvents.clear();
    send(
        id ->
            withInfos(
                new ChangeProperty(id, "c1", NAME, "changed"),
                info("Kept", true),
                info("NotDistributed", false),
                info("AlsoKept", true)));
    assertDistributed(assertInstanceOf(PropertyChanged.class, events.get(0)), "Kept", "AlsoKept");
    assertDistributed(
        assertInstanceOf(PropertyChanged.class, observerEvents.get(0)), "Kept", "AlsoKept");
  }

  @Test
  public void eventsOfCommandsWithoutDistributedInfosHaveNoAdditionalInfos() {
    events.clear();
    send(id -> withInfos(new ChangeProperty(id, "c1", NAME, "changed"), info("Local", false)));
    assertDistributed(assertInstanceOf(PropertyChanged.class, events.get(0)));
  }

  @Test
  public void distributedAdditionalInfosAreCopiedToNoOpAndErrorEvents() {
    assertDistributed(
        assertNoOp(id -> withInfos(new ChangeProperty(id, "c1", NAME, "first"), info("I", true))),
        "I");
    ErrorEvent error =
        assertRejected(
            StandardErrorCode.PROPERTY_NOT_SET,
            id -> withInfos(new ChangeProperty(id, "c2", NAME, "x"), info("I", true)));
    assertEquals(
        List.of(StandardErrorCode.PROPERTY_NOT_SET.code, "I"),
        error.additionalInfos.stream().map(i -> i.kind).collect(Collectors.toList()));
  }

  @Test
  public void distributedAdditionalInfosOfCompositeCommandsAndOfTheirParts() {
    events.clear();
    observerEvents.clear();
    send(
        id ->
            withInfos(
                new CompositeCommand(
                    id,
                    List.of(
                        withInfos(
                            new ChangeProperty(id + "-1", "c1", NAME, "changed"),
                            info("Part", true)),
                        new AddPartition(id + "-2", chunk(node("r", PART, null))))),
                info("Composite", true)));
    CompositeEvent sent = assertInstanceOf(CompositeEvent.class, events.get(0));
    assertDistributed(sent, "Composite");
    assertDistributed(assertInstanceOf(PropertyChanged.class, sent.parts.get(0)), "Part");
    assertDistributed(assertInstanceOf(PartitionAdded.class, sent.parts.get(1)));
    CompositeEvent observed = assertInstanceOf(CompositeEvent.class, observerEvents.get(0));
    assertDistributed(observed, "Composite");
    assertDistributed(observed.parts.get(0), "Part");
  }
}
