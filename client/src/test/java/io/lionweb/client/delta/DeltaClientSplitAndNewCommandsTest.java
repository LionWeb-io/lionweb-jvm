package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaQuery;
import io.lionweb.client.delta.messages.commands.CompositeCommand;
import io.lionweb.client.delta.messages.commands.annotations.MoveAndReplaceAnnotationFromOtherParent;
import io.lionweb.client.delta.messages.commands.annotations.MoveAndReplaceAnnotationInSameParent;
import io.lionweb.client.delta.messages.commands.children.MoveAndReplaceChildFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.commands.children.MoveAndReplaceChildFromOtherContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.children.MoveAndReplaceChildInSameContainmentInSameParent;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.commands.properties.DeleteProperty;
import io.lionweb.client.delta.messages.events.ContinuedEvent;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.children.ChildAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.queries.GetAvailableIdsRequest;
import io.lionweb.client.delta.messages.queries.GetAvailableIdsResponse;
import io.lionweb.client.delta.messages.queries.ListPartitionsRequest;
import io.lionweb.client.delta.messages.queries.ListPartitionsResponse;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsResponse;
import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.Property;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies how the DeltaClient reassembles split events, and the commands and queries added for the
 * 2026.1 delta protocol. Events are crafted by the test and delivered directly to the client, while
 * the commands and queries sent by the client are recorded.
 */
public class DeltaClientSplitAndNewCommandsTest {

  private static final String PARTICIPATION = "participation-1";

  private static final Language LANG = new Language("SplitLang", "split-lang", "split-key", "1");
  private static final Concept ROOT = new Concept(LANG, "Root", "root-id", "root-key");
  private static final Concept ITEM = new Concept(LANG, "Item", "item-id", "item-key");
  private static final Property NAME =
      Property.createOptional("name", LionCoreBuiltins.getString(), "name-id");
  private static final Containment ITEMS = Containment.createMultiple("items", ITEM, "items-id");
  private static final Containment SUB = Containment.createMultiple("sub", ITEM, "sub-id");

  static {
    LANG.addElement(ROOT);
    LANG.addElement(ITEM);
    ROOT.setPartition(true);
    NAME.setKey("name-key");
    ITEMS.setKey("items-key");
    SUB.setKey("sub-key");
    ITEM.addFeature(NAME);
    ITEM.addFeature(SUB);
    ROOT.addFeature(ITEMS);
  }

  private static final MetaPointer NAME_MP = NAME.toMetaPointer();
  private static final MetaPointer SUB_MP = SUB.toMetaPointer();
  private static final MetaPointer ITEMS_MP = ITEMS.toMetaPointer();

  private final List<DeltaCommand> commands = new ArrayList<>();
  private final List<DeltaQuery> queries = new ArrayList<>();
  private final List<String> anomalies = new ArrayList<>();
  private DeltaClient client;
  private DynamicNode root;
  private DynamicNode item;

  @BeforeEach
  public void setup() {
    InMemoryDeltaChannel channel = new InMemoryDeltaChannel();
    channel.registerQueryReceiver(
        query -> {
          queries.add(query);
          if (query instanceof SignOnRequest) {
            return new SignOnResponse(query.queryId, PARTICIPATION);
          } else if (query instanceof GetAvailableIdsRequest) {
            return new GetAvailableIdsResponse(query.queryId, new String[] {"id-1", "id-2"});
          } else if (query instanceof ListPartitionsRequest) {
            return new ListPartitionsResponse(query.queryId, new SerializationChunk());
          }
          return new SubscribeToPartitionContentsResponse(query.queryId, new SerializationChunk());
        });
    channel.registerCommandReceiver((participationId, command) -> commands.add(command));
    client = new DeltaClient(channel, "client", "repo");
    client.registerLanguage(LANG);
    client.setEventSequenceListener(
        new DeltaEventSequenceListener() {
          @Override
          public void splitEventNotReassembled(
              long sequenceNumber, @NotNull String errorCode, @NotNull String message) {
            anomalies.add(errorCode + "(" + sequenceNumber + ")");
          }
        });
    client.sendSignOnRequest();
    root = new DynamicNode("root", ROOT);
    item = new DynamicNode("item", ITEM);
    root.addChild(ITEMS, item);
    client.monitorPartition(root);
  }

  /** The chunk of a new item n1 holding n2, split in two chunks: [n1] and [n2]. */
  private static SerializationChunk[] splitNewItem() {
    DynamicNode n1 = new DynamicNode("n1", ITEM);
    DynamicNode n2 = new DynamicNode("n2", ITEM);
    n1.addChild(SUB, n2);
    SerializationChunk whole =
        SerializationProvider.getStandardJsonSerialization(LionWebVersion.currentVersion)
            .serializeTreeToSerializationChunk(n1);
    SerializationChunk first = new SerializationChunk();
    SerializationChunk second = new SerializationChunk();
    for (SerializedClassifierInstance node : whole.getClassifierInstances()) {
      if (node.getID().equals("n1")) {
        node.setParentNodeID("item");
        first.addClassifierInstance(node);
      } else {
        second.addClassifierInstance(node);
      }
    }
    return new SerializationChunk[] {first, second};
  }

  private static ChildAdded splitChildAdded(int sequenceNumber, SerializationChunk chunk) {
    ChildAdded event = new ChildAdded(sequenceNumber, "item", chunk, SUB_MP, 0);
    event.setSplit(true);
    event.addSource(new CommandSource("participation-2", "cmd-1"));
    return event;
  }

  private static ContinuedEvent continued(
      int sequenceNumber, SerializationChunk chunk, boolean completed, int chunkNumber, int of) {
    ContinuedEvent event = new ContinuedEvent(sequenceNumber, chunk, completed, chunkNumber, of);
    event.addSource(new CommandSource("participation-2", "cmd-1"));
    return event;
  }

  private static SerializationChunk emptyChunk() {
    return new SerializationChunk();
  }

  //
  // Split events
  //

  @Test
  public void splitEventIsAppliedOnceComplete() {
    SerializationChunk[] chunks = splitNewItem();
    client.receiveEvent(splitChildAdded(1, chunks[0]));
    assertTrue(item.getChildren(SUB).isEmpty());
    client.receiveEvent(continued(2, emptyChunk(), false, 1, 1));
    assertTrue(item.getChildren(SUB).isEmpty());
    client.receiveEvent(continued(3, chunks[1], true, 2, 1));

    assertEquals(1, item.getChildren(SUB).size());
    Node n1 = item.getChildren(SUB).get(0);
    assertEquals("n1", n1.getID());
    assertEquals(1, n1.getChildren(SUB).size());
    assertEquals("n2", n1.getChildren(SUB).get(0).getID());
    assertEquals(3, client.getLastSequenceNumber());
    assertTrue(anomalies.isEmpty(), anomalies.toString());
  }

  @Test
  public void splitEventIsReassembledInOrderOfSequenceNumber() {
    SerializationChunk[] chunks = splitNewItem();
    client.receiveEvent(continued(2, chunks[1], true, 1, 1));
    client.receiveEvent(splitChildAdded(1, chunks[0]));
    assertEquals(1, item.getChildren(SUB).size());
    assertEquals(1, item.getChildren(SUB).get(0).getChildren(SUB).size());
    assertTrue(anomalies.isEmpty(), anomalies.toString());
  }

  @Test
  public void splitEventInterruptedByAnotherEventIsDiscarded() {
    SerializationChunk[] chunks = splitNewItem();
    client.receiveEvent(splitChildAdded(1, chunks[0]));
    client.receiveEvent(new PropertyChanged(2, "item", NAME_MP, "renamed", null));
    assertEquals("renamed", item.getPropertyValue(NAME));
    assertTrue(item.getChildren(SUB).isEmpty());
    assertEquals(List.of(StandardErrorCode.INTERRUPTED_CONTINUED_CHUNK.code + "(2)"), anomalies);

    // A continued chunk without the split event is reported too
    client.receiveEvent(continued(3, chunks[1], true, 1, 1));
    assertTrue(item.getChildren(SUB).isEmpty());
    assertEquals(StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE.code + "(3)", anomalies.get(1));
  }

  @Test
  public void continuedEventsMustMatchTheSplitEvent() {
    SerializationChunk[] chunks = splitNewItem();
    client.receiveEvent(splitChildAdded(1, chunks[0]));
    // Refers to another event
    client.receiveEvent(continued(2, chunks[1], true, 1, 7));
    assertEquals(
        List.of(StandardErrorCode.UNKNOWN_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK.code + "(2)"),
        anomalies);
    assertTrue(item.getChildren(SUB).isEmpty());

    // Different origin commands
    anomalies.clear();
    client.receiveEvent(splitChildAdded(3, splitNewItem()[0]));
    ContinuedEvent otherOrigin = new ContinuedEvent(4, chunks[1], true, 1, 3);
    otherOrigin.addSource(new CommandSource("participation-2", "cmd-other"));
    client.receiveEvent(otherOrigin);
    assertEquals(
        List.of(StandardErrorCode.INVALID_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK.code + "(4)"),
        anomalies);
    assertTrue(item.getChildren(SUB).isEmpty());
  }

  @Test
  public void duplicateContinuedChunkIsIgnored() {
    SerializationChunk[] chunks = splitNewItem();
    client.receiveEvent(splitChildAdded(1, chunks[0]));
    client.receiveEvent(continued(2, emptyChunk(), false, 1, 1));
    client.receiveEvent(continued(3, emptyChunk(), false, 1, 1));
    assertEquals(List.of(StandardErrorCode.DUPLICATE_CONTINUED_CHUNK.code + "(3)"), anomalies);
    client.receiveEvent(continued(4, chunks[1], true, 2, 1));
    assertEquals(1, item.getChildren(SUB).size());
  }

  //
  // New commands and queries
  //

  @Test
  public void moveAndReplaceCommands() {
    client.sendMoveAndReplaceChildFromContainmentInOtherParentCommand(
        "a", ITEMS_MP, 1, "b", SUB_MP, 2, "replaced", "moved");
    MoveAndReplaceChildFromContainmentInOtherParent c1 =
        assertInstanceOf(MoveAndReplaceChildFromContainmentInOtherParent.class, lastCommand());
    assertEquals("a", c1.oldParent);
    assertEquals(ITEMS_MP, c1.oldContainment);
    assertEquals(1, c1.oldIndex);
    assertEquals("b", c1.newParent);
    assertEquals(SUB_MP, c1.newContainment);
    assertEquals(2, c1.newIndex);
    assertEquals("replaced", c1.replacedChild);
    assertEquals("moved", c1.movedChild);

    client.sendMoveAndReplaceChildFromOtherContainmentInSameParentCommand(
        "a", ITEMS_MP, 1, SUB_MP, 0, "replaced", "moved");
    MoveAndReplaceChildFromOtherContainmentInSameParent c2 =
        assertInstanceOf(MoveAndReplaceChildFromOtherContainmentInSameParent.class, lastCommand());
    assertEquals("a", c2.parent);
    assertEquals(SUB_MP, c2.newContainment);
    assertEquals(0, c2.newIndex);

    client.sendMoveAndReplaceChildInSameContainmentInSameParentCommand(
        "a", ITEMS_MP, 3, 1, "replaced", "moved");
    MoveAndReplaceChildInSameContainmentInSameParent c3 =
        assertInstanceOf(MoveAndReplaceChildInSameContainmentInSameParent.class, lastCommand());
    assertEquals(3, c3.oldIndex);
    assertEquals(-2, c3.indexOffset);

    client.sendMoveAndReplaceAnnotationFromOtherParentCommand("a", 0, "b", 1, "replaced", "moved");
    MoveAndReplaceAnnotationFromOtherParent c4 =
        assertInstanceOf(MoveAndReplaceAnnotationFromOtherParent.class, lastCommand());
    assertEquals("a", c4.oldParent);
    assertEquals("b", c4.newParent);
    assertEquals(1, c4.newIndex);

    client.sendMoveAndReplaceAnnotationInSameParentCommand("a", 0, 2, "replaced", "moved");
    MoveAndReplaceAnnotationInSameParent c5 =
        assertInstanceOf(MoveAndReplaceAnnotationInSameParent.class, lastCommand());
    assertEquals(0, c5.oldIndex);
    assertEquals(2, c5.indexOffset);
  }

  @Test
  public void compositeCommandPartsGetTheirOwnIds() {
    client.sendCompositeCommand(
        Arrays.asList(
            id -> new ChangeProperty(id, "item", NAME_MP, "x"),
            id -> new DeleteProperty(id, "item", NAME_MP)));
    CompositeCommand composite = assertInstanceOf(CompositeCommand.class, lastCommand());
    assertEquals(2, composite.parts.size());
    assertEquals(composite.commandId + "-1", composite.parts.get(0).commandId);
    assertEquals(composite.commandId + "-2", composite.parts.get(1).commandId);
    assertInstanceOf(ChangeProperty.class, composite.parts.get(0));
    assertInstanceOf(DeleteProperty.class, composite.parts.get(1));
  }

  @Test
  public void newQueries() {
    GetAvailableIdsResponse ids = client.sendGetAvailableIdsRequest(2);
    assertArrayEquals(new String[] {"id-1", "id-2"}, ids.getIds());
    assertEquals(2, ((GetAvailableIdsRequest) lastQuery()).count);

    client.sendListPartitionsRequest(3);
    assertEquals(3, ((ListPartitionsRequest) lastQuery()).depthLimit);

    assertThrows(IllegalArgumentException.class, () -> client.sendListPartitionsRequest(-1));
    assertThrows(IllegalArgumentException.class, () -> client.sendGetAvailableIdsRequest(-1));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.sendInformAboutChangingPartitionsRequest(true, true, -1));
  }

  private DeltaCommand lastCommand() {
    return commands.get(commands.size() - 1);
  }

  private DeltaQuery lastQuery() {
    return queries.get(queries.size() - 1);
  }
}
