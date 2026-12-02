package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.annotations.AddAnnotation;
import io.lionweb.client.delta.messages.commands.annotations.MoveAndReplaceAnnotationFromOtherParent;
import io.lionweb.client.delta.messages.commands.annotations.MoveAndReplaceAnnotationInSameParent;
import io.lionweb.client.delta.messages.commands.annotations.MoveAnnotationFromOtherParent;
import io.lionweb.client.delta.messages.commands.annotations.MoveAnnotationInSameParent;
import io.lionweb.client.delta.messages.commands.children.MoveAndReplaceChildFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.commands.children.MoveAndReplaceChildFromOtherContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.children.MoveAndReplaceChildInSameContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.inmemory.InMemoryServer;
import io.lionweb.language.Annotation;
import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.Property;
import io.lionweb.model.AnnotationInstance;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicAnnotationInstance;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Verifies that the DeltaClient applies to the local nodes the events produced by the in-memory
 * server for commands sent by another participation: annotation moves, moves replacing a node, and
 * classifier changes.
 */
public class DeltaClientEventHandlingTest extends AbstractDeltaProtocolTest {

  private static final Language LANG =
      new Language("EventsLang", "events-lang", "events-lang-key", "1");
  private static final Concept ITEM = new Concept(LANG, "Item", "item-id", "item-key");
  private static final Concept SPECIAL_ITEM =
      new Concept(LANG, "SpecialItem", "special-item-id", "special-item-key");
  private static final Concept BOX = new Concept(LANG, "Box", "box-id", "box-key");
  private static final Annotation COMMENT =
      new Annotation(LANG, "Comment", "comment-id", "comment-key");
  private static final Annotation NOTE = new Annotation(LANG, "Note", "note-id", "note-key");
  private static final Containment LEFT = Containment.createMultiple("left", ITEM, "box-left-id");
  private static final Containment RIGHT =
      Containment.createMultiple("right", ITEM, "box-right-id");
  private static final Containment CHILDREN =
      Containment.createMultiple("children", ITEM, "item-children-id");
  private static final Property NAME =
      Property.createOptional("name", LionCoreBuiltins.getString(), "item-name-id");

  static {
    LANG.addElement(ITEM);
    LANG.addElement(SPECIAL_ITEM);
    LANG.addElement(BOX);
    LANG.addElement(COMMENT);
    LANG.addElement(NOTE);
    BOX.setPartition(true);
    SPECIAL_ITEM.setExtendedConcept(ITEM);
    LEFT.setKey("box-left-key");
    BOX.addFeature(LEFT);
    RIGHT.setKey("box-right-key");
    BOX.addFeature(RIGHT);
    CHILDREN.setKey("item-children-key");
    ITEM.addFeature(CHILDREN);
    NAME.setKey("item-name-key");
    ITEM.addFeature(NAME);
  }

  private static final MetaPointer LEFT_MP = LEFT.toMetaPointer();
  private static final MetaPointer RIGHT_MP = RIGHT.toMetaPointer();
  private static final MetaPointer CHILDREN_MP = CHILDREN.toMetaPointer();

  private InMemoryServer server;
  private DeltaChannel senderChannel;
  private String senderParticipation;
  private DeltaClient client;

  /** The local copy of the partition, kept in sync by the client. */
  private DynamicNode box;

  /**
   * Stores the given partition on the server, and loads a local copy of it, kept in sync by a
   * DeltaClient. Commands are sent by another participation.
   */
  private void prepare(DynamicNode partition) {
    server = createServerWithRepository();
    server.createPartitionFromChunk(
        "MyRepo",
        serializationWithLang()
            .serializeTreeToSerializationChunk(partition)
            .getClassifierInstances());
    box =
        (DynamicNode)
            serializationWithLang()
                .deserializeSerializationChunk(
                    SerializationChunk.fromNodes(
                        LionWebVersion.v2024_1,
                        server.retrieve("MyRepo", List.of("box"), Integer.MAX_VALUE)))
                .stream()
                .filter(n -> "box".equals(n.getID()))
                .findFirst()
                .orElseThrow();

    client = new DeltaClient(prepareChannel(server), "observer", REPOSITORY_ID);
    client.registerLanguage(LANG);
    client.sendSignOnRequest();
    client.monitorPartition(box);

    senderChannel = prepareChannel(server);
    senderParticipation =
        ((SignOnResponse)
                senderChannel.sendQuery(
                    queryId ->
                        new SignOnRequest(
                            queryId, DeltaProtocolVersion.v2026_1, "sender", REPOSITORY_ID)))
            .participationId;
  }

  /**
   * A partition with box.left = [i1, i2, i3], box.right = [i4], i4.children = [i5], i5.children =
   * [i6], box annotations = [a1, a2, a3], a2 annotations = [a6], i1 annotations = [a4] and i5
   * annotations = [a5].
   */
  private void prepare() {
    DynamicNode partition = new DynamicNode("box", BOX);
    DynamicNode i1 = new DynamicNode("i1", ITEM);
    partition.addChild(LEFT, i1);
    partition.addChild(LEFT, new DynamicNode("i2", ITEM));
    partition.addChild(LEFT, new DynamicNode("i3", ITEM));
    DynamicNode i4 = new DynamicNode("i4", ITEM);
    partition.addChild(RIGHT, i4);
    DynamicNode i5 = new DynamicNode("i5", ITEM);
    i4.addChild(CHILDREN, i5);
    i5.addChild(CHILDREN, new DynamicNode("i6", ITEM));
    i5.addAnnotation(new DynamicAnnotationInstance("a5", COMMENT));
    partition.addAnnotation(new DynamicAnnotationInstance("a1", COMMENT));
    DynamicAnnotationInstance a2 = new DynamicAnnotationInstance("a2", COMMENT);
    a2.addAnnotation(new DynamicAnnotationInstance("a6", COMMENT));
    partition.addAnnotation(a2);
    partition.addAnnotation(new DynamicAnnotationInstance("a3", COMMENT));
    i1.addAnnotation(new DynamicAnnotationInstance("a4", COMMENT));
    prepare(partition);
  }

  /** A partition whose left containment and annotations hold nodes with the given ids. */
  private void prepareList(List<String> itemIds, List<String> annotationIds) {
    DynamicNode partition = new DynamicNode("box", BOX);
    itemIds.forEach(id -> partition.addChild(LEFT, new DynamicNode(id, ITEM)));
    annotationIds.forEach(
        id -> partition.addAnnotation(new DynamicAnnotationInstance(id, COMMENT)));
    prepare(partition);
  }

  private JsonSerialization serializationWithLang() {
    JsonSerialization ser = serialization();
    ser.registerLanguage(LANG);
    ser.enableDynamicNodes();
    return ser;
  }

  private void send(Function<String, DeltaCommand> commandProducer) {
    senderChannel.sendCommand(senderParticipation, commandProducer);
  }

  private static List<String> ids(List<? extends ClassifierInstance<?>> instances) {
    return instances.stream().map(ClassifierInstance::getID).collect(Collectors.toList());
  }

  private Node child(String... path) {
    Node current = box;
    for (String id : path) {
      current = find(current, id);
    }
    return current;
  }

  private static Node find(Node parent, String id) {
    return io.lionweb.model.ClassifierInstanceUtils.getChildren(parent).stream()
        .filter(n -> id.equals(n.getID()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("Child " + id + " not found in " + parent));
  }

  //
  // Annotation moves
  //

  @Test
  public void annotationMovedInSameParent() {
    prepareList(List.of(), Arrays.asList("A", "B", "C", "D"));
    AnnotationInstance b = box.getAnnotations().get(1);

    send(commandId -> new MoveAnnotationInSameParent(commandId, 2, "B", "box", 1));
    assertEquals(Arrays.asList("A", "C", "D", "B"), ids(box.getAnnotations()));
    assertSame(b, box.getAnnotations().get(3));
    assertSame(box, b.getParent());

    send(commandId -> new MoveAnnotationInSameParent(commandId, -3, "B", "box", 3));
    assertEquals(Arrays.asList("B", "A", "C", "D"), ids(box.getAnnotations()));
  }

  @Test
  public void annotationMovedFromOtherParent() {
    prepare();
    AnnotationInstance a4 = child("i1").getAnnotations().get(0);

    send(commandId -> new MoveAnnotationFromOtherParent(commandId, "box", 1, "a4", "i1", 0));

    assertEquals(Arrays.asList("a1", "a4", "a2", "a3"), ids(box.getAnnotations()));
    assertEquals(List.of(), child("i1").getAnnotations());
    assertSame(a4, box.getAnnotations().get(1));
    assertSame(box, a4.getParent());
  }

  //
  // Moves replacing a node
  //

  @Test
  public void childMovedAndReplacedFromContainmentInOtherParent() {
    prepare();
    Node i2 = child("i2");

    // Move box.left[1] (i2) replacing i4.children[0] (i5, with child i6 and annotation a5)
    send(
        commandId ->
            new MoveAndReplaceChildFromContainmentInOtherParent(
                commandId, "i4", CHILDREN_MP, 0, "box", LEFT_MP, 1, "i5", "i2"));

    assertEquals(Arrays.asList("i1", "i3"), ids(box.getChildren(LEFT)));
    assertEquals(List.of("i2"), ids(child("i4").getChildren(CHILDREN)));
    assertSame(i2, child("i4", "i2"));
    assertSame(child("i4"), i2.getParent());
  }

  @Test
  public void childMovedAndReplacedFromOtherContainmentInSameParent() {
    prepare();
    Node i1 = child("i1");

    // Move box.left[0] (i1) replacing box.right[0] (i4)
    send(
        commandId ->
            new MoveAndReplaceChildFromOtherContainmentInSameParent(
                commandId, RIGHT_MP, 0, "i4", "i1", "box", LEFT_MP, 0));

    assertEquals(Arrays.asList("i2", "i3"), ids(box.getChildren(LEFT)));
    assertEquals(List.of("i1"), ids(box.getChildren(RIGHT)));
    assertSame(i1, box.getChildren(RIGHT).get(0));
    assertEquals(List.of("a4"), ids(i1.getAnnotations()));
  }

  @Test
  public void childMovedAndReplacedInSameContainmentMovingForward() {
    // Example of the specification: moving X with indexOffset = 3, replacing F
    prepareList(Arrays.asList("A", "B", "C", "X", "D", "E", "F", "G"), List.of());

    send(
        commandId ->
            new MoveAndReplaceChildInSameContainmentInSameParent(
                commandId, "box", LEFT_MP, 3, 3, "F", "X"));

    assertEquals(Arrays.asList("A", "B", "C", "D", "E", "X", "G"), ids(box.getChildren(LEFT)));
  }

  @Test
  public void childMovedAndReplacedInSameContainmentMovingBackward() {
    // Example of the specification: moving X with indexOffset = -3, replacing B
    prepareList(Arrays.asList("A", "B", "C", "D", "X", "E", "F"), List.of());

    send(
        commandId ->
            new MoveAndReplaceChildInSameContainmentInSameParent(
                commandId, "box", LEFT_MP, -3, 4, "B", "X"));

    assertEquals(Arrays.asList("A", "X", "C", "D", "E", "F"), ids(box.getChildren(LEFT)));
  }

  @Test
  public void annotationMovedAndReplacedFromOtherParent() {
    prepare();
    AnnotationInstance a4 = child("i1").getAnnotations().get(0);

    // Move a4 from i1 replacing box.annotations[1] (a2, annotated with a6)
    send(
        commandId ->
            new MoveAndReplaceAnnotationFromOtherParent(commandId, "box", 1, "a2", "a4", "i1", 0));

    assertEquals(Arrays.asList("a1", "a4", "a3"), ids(box.getAnnotations()));
    assertEquals(List.of(), child("i1").getAnnotations());
    assertSame(a4, box.getAnnotations().get(1));
  }

  @Test
  public void annotationMovedAndReplacedInSameParent() {
    prepareList(List.of(), Arrays.asList("A", "B", "C", "X", "D", "E", "F", "G"));

    send(commandId -> new MoveAndReplaceAnnotationInSameParent(commandId, 3, "F", "X", "box", 3));
    assertEquals(Arrays.asList("A", "B", "C", "D", "E", "X", "G"), ids(box.getAnnotations()));

    send(commandId -> new MoveAndReplaceAnnotationInSameParent(commandId, -4, "B", "X", "box", 5));
    assertEquals(Arrays.asList("A", "X", "C", "D", "E", "G"), ids(box.getAnnotations()));
  }

  //
  // Annotations added at an index
  //

  @Test
  public void annotationAddedAtIndex() {
    prepareList(List.of(), Arrays.asList("A", "B"));
    JsonSerialization ser = serializationWithLang();

    send(
        commandId ->
            new AddAnnotation(
                commandId,
                "box",
                ser.serializeTreeToSerializationChunk(new DynamicAnnotationInstance("N", COMMENT)),
                1));

    assertEquals(Arrays.asList("A", "N", "B"), ids(box.getAnnotations()));
    assertSame(box, box.getAnnotations().get(1).getParent());

    // The new annotation is monitored
    send(
        commandId ->
            new AddAnnotation(
                commandId,
                "N",
                ser.serializeTreeToSerializationChunk(new DynamicAnnotationInstance("M", COMMENT)),
                0));
    assertEquals(List.of("M"), ids(box.getAnnotations().get(1).getAnnotations()));
  }

  //
  // Classifier changes
  //

  @Test
  public void classifierOfDynamicNodeChangedInPlace() {
    prepare();
    DynamicNode i1 = (DynamicNode) child("i1");

    send(commandId -> new ChangeClassifier(commandId, "i1", SPECIAL_ITEM.toMetaPointer()));

    assertSame(SPECIAL_ITEM, i1.getClassifier());
    assertSame(i1, box.getChildren(LEFT).get(0));
    assertEquals(List.of("a4"), ids(i1.getAnnotations()));

    // The node is still monitored
    i1.setPropertyValue(NAME, "local");
    send(commandId -> new ChangeProperty(commandId, "i1", NAME.toMetaPointer(), "remote"));
    assertEquals("remote", i1.getPropertyValue(NAME));
  }

  @Test
  public void classifierOfDynamicAnnotationChangedInPlace() {
    prepare();
    DynamicAnnotationInstance a1 = (DynamicAnnotationInstance) box.getAnnotations().get(0);

    send(commandId -> new ChangeClassifier(commandId, "a1", NOTE.toMetaPointer()));

    assertSame(NOTE, a1.getClassifier());
    assertSame(a1, box.getAnnotations().get(0));
  }
}
