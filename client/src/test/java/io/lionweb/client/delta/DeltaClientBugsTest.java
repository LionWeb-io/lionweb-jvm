package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.client.inmemory.InMemoryServer;
import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Enumeration;
import io.lionweb.language.EnumerationLiteral;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.Property;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.model.impl.EnumerationValueImpl;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.data.SerializationChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Regression tests for bugs of the DeltaClient. */
public class DeltaClientBugsTest extends AbstractDeltaProtocolTest {

  private static final Language LANG = new Language("BugsLang", "bugs-lang", "bugs-lang-key", "1");
  private static final Concept ROOT = new Concept(LANG, "Root", "root-id", "root-key");
  private static final Concept ITEM = new Concept(LANG, "Item", "item-id", "item-key");
  private static final Enumeration COLOR = new Enumeration(LANG, "Color", "color-id");
  private static final EnumerationLiteral RED = new EnumerationLiteral(COLOR, "Red", "red-id");
  private static final EnumerationLiteral BLUE = new EnumerationLiteral(COLOR, "Blue", "blue-id");
  private static final Property COUNT =
      Property.createOptional("count", LionCoreBuiltins.getInteger(), "count-id");
  private static final Property PAINT = Property.createOptional("paint", COLOR, "paint-id");
  private static final Containment ITEMS = Containment.createMultiple("items", ITEM, "items-id");
  private static final Containment SUB = Containment.createMultiple("sub", ITEM, "sub-id");

  static {
    LANG.addElement(ROOT);
    LANG.addElement(ITEM);
    LANG.addElement(COLOR);
    COLOR.setKey("color-key");
    RED.setKey("red");
    BLUE.setKey("blue");
    COLOR.addLiteral(RED);
    COLOR.addLiteral(BLUE);
    ROOT.setPartition(true);
    COUNT.setKey("count-key");
    PAINT.setKey("paint-key");
    ITEMS.setKey("items-key");
    SUB.setKey("sub-key");
    ITEM.addFeature(COUNT);
    ITEM.addFeature(PAINT);
    ITEM.addFeature(SUB);
    ROOT.addFeature(ITEMS);
  }

  private DeltaClient client1;
  private DeltaClient client2;
  private DynamicNode root1;
  private Node root2;
  private InMemoryServer server;

  @BeforeEach
  public void setup() {
    server = createServerWithRepository();
    JsonSerialization ser = serializationWithLang();
    root1 = new DynamicNode("root", ROOT);
    server.createPartition("MyRepo", root1, ser);
    root2 = (Node) server.retrieveAsClassifierInstance("MyRepo", "root", ser);
    assertNotNull(root2);

    client1 = new DeltaClient(prepareChannel(server), "client-1", REPOSITORY_ID);
    client1.registerLanguage(LANG);
    client1.sendSignOnRequest();
    client1.monitorPartition(root1);

    client2 = new DeltaClient(prepareChannel(server), "client-2", REPOSITORY_ID);
    client2.registerLanguage(LANG);
    client2.sendSignOnRequest();
    client2.monitorPartition(root2);
  }

  /** Issue 490: Integer and enumeration values must be converted in both directions. */
  @Test
  public void propertyValuesAreConverted() {
    DynamicNode item1 = new DynamicNode("item", ITEM);
    root1.addChild(ITEMS, item1);
    Node item2 = root2.getChildren(ITEMS).get(0);

    item1.setPropertyValue(COUNT, 5);
    item1.setPropertyValue(PAINT, new EnumerationValueImpl(RED));
    assertEquals(5, item2.getPropertyValue(COUNT));
    assertEquals(new EnumerationValueImpl(RED), item2.getPropertyValue(PAINT));

    item1.setPropertyValue(COUNT, 7);
    item1.setPropertyValue(PAINT, new EnumerationValueImpl(BLUE));
    assertEquals(7, item2.getPropertyValue(COUNT));
    assertEquals(new EnumerationValueImpl(BLUE), item2.getPropertyValue(PAINT));

    // The other direction
    item2.setPropertyValue(COUNT, 9);
    item2.setPropertyValue(PAINT, new EnumerationValueImpl(RED));
    assertEquals(9, item1.getPropertyValue(COUNT));
    assertEquals(new EnumerationValueImpl(RED), item1.getPropertyValue(PAINT));
  }

  /** Issue 489: the descendants of an added child must be sent. */
  @Test
  public void addedChildIsSentWithDescendants() {
    DynamicNode item = new DynamicNode("item", ITEM);
    DynamicNode sub = new DynamicNode("sub", ITEM);
    item.addChild(SUB, sub);
    sub.addChild(SUB, new DynamicNode("subsub", ITEM));
    root1.addChild(ITEMS, item);

    Node item2 = root2.getChildren(ITEMS).get(0);
    assertEquals(1, item2.getChildren(SUB).size());
    assertEquals("sub", item2.getChildren(SUB).get(0).getID());
    assertEquals(1, item2.getChildren(SUB).get(0).getChildren(SUB).size());
  }

  /** Issue 489: the descendants of a replacement child must be sent. */
  @Test
  public void replacementChildIsSentWithDescendants() {
    root1.addChild(ITEMS, new DynamicNode("old", ITEM));
    DynamicNode replacement = new DynamicNode("new", ITEM);
    replacement.addChild(SUB, new DynamicNode("new-sub", ITEM));
    client1.sendReplaceChildCommand("root", ITEMS.toMetaPointer(), 0, "old", replacement);

    Node item2 = root2.getChildren(ITEMS).get(0);
    assertEquals("new", item2.getID());
    assertEquals(1, item2.getChildren(SUB).size());
  }

  /** Issue 489: the descendants of an added partition must be stored. */
  @Test
  public void addedPartitionIsSentWithDescendants() {
    DynamicNode partition = new DynamicNode("root-b", ROOT);
    DynamicNode item = new DynamicNode("item-b", ITEM);
    item.addChild(SUB, new DynamicNode("sub-b", ITEM));
    partition.addChild(ITEMS, item);
    client1.sendAddPartitionCommand(partition);

    assertEquals(1, server.retrieve("MyRepo", java.util.List.of("sub-b"), 0).size());
  }

  /** Issue 491: events concerning nodes added by the client itself must be applied. */
  @Test
  public void eventsOnNodesAddedByTheClientAreApplied() {
    DynamicNode item1 = new DynamicNode("item", ITEM);
    DynamicNode sub1 = new DynamicNode("sub", ITEM);
    item1.addChild(SUB, sub1);
    root1.addChild(ITEMS, item1);

    Node item2 = root2.getChildren(ITEMS).get(0);
    item2.setPropertyValue(COUNT, 3);
    item2.getChildren(SUB).get(0).setPropertyValue(COUNT, 4);

    assertEquals(3, item1.getPropertyValue(COUNT));
    assertEquals(4, sub1.getPropertyValue(COUNT));
  }

  /** Issue 491: nodes received through a ChildReplaced are monitored with their descendants. */
  @Test
  public void eventsOnNodesAddedByRemoteReplaceAreApplied() {
    root1.addChild(ITEMS, new DynamicNode("old", ITEM));
    DynamicNode replacement = new DynamicNode("new", ITEM);
    replacement.addChild(SUB, new DynamicNode("new-sub", ITEM));
    client2.sendReplaceChildCommand("root", ITEMS.toMetaPointer(), 0, "old", replacement);
    Node sub1 = root1.getChildren(ITEMS).get(0).getChildren(SUB).get(0);

    // A third client, loading the current state, changes the descendant of the replacement
    Node root3 =
        (Node)
            serializationWithLang()
                .deserializeSerializationChunk(
                    SerializationChunk.fromNodes(
                        LionWebVersion.v2024_1,
                        server.retrieve("MyRepo", java.util.List.of("root"), Integer.MAX_VALUE)))
                .stream()
                .filter(n -> "root".equals(n.getID()))
                .findFirst()
                .get();
    DeltaClient client3 = new DeltaClient(prepareChannel(server), "client-3", REPOSITORY_ID);
    client3.registerLanguage(LANG);
    client3.sendSignOnRequest();
    client3.monitorPartition(root3);
    root3.getChildren(ITEMS).get(0).getChildren(SUB).get(0).setPropertyValue(COUNT, 11);

    assertEquals(11, sub1.getPropertyValue(COUNT));
  }

  /** Issue 491: removed children are not tracked anymore. */
  @Test
  public void removedChildrenAreNotUpdatedAnymore() {
    DynamicNode item1 = new DynamicNode("item", ITEM);
    root1.addChild(ITEMS, item1);
    Node item2 = root2.getChildren(ITEMS).get(0);
    root1.removeChild(item1);
    assertEquals(0, root2.getChildren(ITEMS).size());
    item2.setPropertyValue(COUNT, 1);
    assertNull(item1.getPropertyValue(COUNT));
  }

  /** Issue 492: an ErrorResponse to a query is reported with its code and message. */
  @Test
  public void queryErrorsAreReported() {
    ErrorEventReceivedException e =
        assertThrows(
            ErrorEventReceivedException.class,
            () -> client1.sendSubscribeToPartitionContentsRequest("unknown-partition"));
    assertTrue(e.getMessage().contains("Unknown partition"));

    // A client which did not sign on gets an error for the other queries
    DeltaClient notSignedOn = new DeltaClient(prepareChannel(server), "client-3", REPOSITORY_ID);
    assertThrows(
        ErrorEventReceivedException.class,
        () -> notSignedOn.sendUnsubscribeFromPartitionContentsRequest("root"));
    assertThrows(
        ErrorEventReceivedException.class,
        () -> notSignedOn.sendListAndSubscribePartitionsRequest());
  }

  private JsonSerialization serializationWithLang() {
    JsonSerialization ser = serialization();
    ser.registerLanguage(LANG);
    ser.enableDynamicNodes();
    return ser;
  }
}
