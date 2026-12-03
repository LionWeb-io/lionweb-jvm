package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaQuery;
import io.lionweb.client.delta.messages.commands.properties.AddProperty;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.commands.properties.DeleteProperty;
import io.lionweb.client.delta.messages.events.ClassifierChanged;
import io.lionweb.client.delta.messages.events.CompositeEvent;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.NoOp;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.children.ChildDeleted;
import io.lionweb.client.delta.messages.events.properties.PropertyAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.events.references.ReferenceAdded;
import io.lionweb.client.delta.messages.events.references.ReferenceChanged;
import io.lionweb.client.delta.messages.queries.participations.ReconnectRequest;
import io.lionweb.client.delta.messages.queries.participations.ReconnectResponse;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsResponse;
import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.Property;
import io.lionweb.language.Reference;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.ReferenceValue;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies how the DeltaClient handles the sequence numbers and the origin of the events, and the
 * commands it sends. Events are crafted by the test and delivered directly to the client, while the
 * commands and queries sent by the client are recorded.
 */
public class DeltaClientSequenceAndOriginTest {

  private static final String PARTICIPATION = "participation-1";
  private static final String OTHER_PARTICIPATION = "participation-2";

  private static final Language LANG = new Language("SeqLang", "seq-lang", "seq-lang-key", "1");
  private static final Concept ROOT = new Concept(LANG, "Root", "root-id", "root-key");
  private static final Concept ITEM = new Concept(LANG, "Item", "item-id", "item-key");
  private static final Property NAME =
      Property.createOptional("name", LionCoreBuiltins.getString(), "name-id");
  private static final Containment ITEMS = Containment.createMultiple("items", ITEM, "items-id");
  private static final Containment SUB = Containment.createMultiple("sub", ITEM, "sub-id");
  private static final Reference REFS = Reference.createMultiple("refs", ITEM, "refs-id");

  static {
    LANG.addElement(ROOT);
    LANG.addElement(ITEM);
    ROOT.setPartition(true);
    NAME.setKey("name-key");
    ITEMS.setKey("items-key");
    SUB.setKey("sub-key");
    REFS.setKey("refs-key");
    ITEM.addFeature(NAME);
    ITEM.addFeature(SUB);
    ITEM.addFeature(REFS);
    ROOT.addFeature(ITEMS);
  }

  private static final MetaPointer NAME_MP = NAME.toMetaPointer();

  private final List<DeltaCommand> commands = new ArrayList<>();
  private final List<DeltaQuery> queries = new ArrayList<>();
  private final List<String> sequenceAnomalies = new ArrayList<>();
  private InMemoryDeltaChannel channel;
  private DeltaClient client;
  private DynamicNode root;
  private DynamicNode item;
  private DynamicNode sub;

  /** A channel answering the queries as a repository would, and recording commands and queries. */
  private InMemoryDeltaChannel prepareChannel() {
    InMemoryDeltaChannel result = new InMemoryDeltaChannel();
    result.registerQueryReceiver(
        query -> {
          queries.add(query);
          if (query instanceof SignOnRequest) {
            return new SignOnResponse(query.queryId, PARTICIPATION);
          } else if (query instanceof ReconnectRequest) {
            return new ReconnectResponse(query.queryId, 0);
          }
          return new SubscribeToPartitionContentsResponse(query.queryId, new SerializationChunk());
        });
    result.registerCommandReceiver((participationId, command) -> commands.add(command));
    return result;
  }

  private void prepareClient(DeltaClient newClient) {
    client = newClient;
    client.registerLanguage(LANG);
    client.setEventSequenceListener(
        new DeltaEventSequenceListener() {
          @Override
          public void outOfOrderEventReceived(long expected, long received) {
            sequenceAnomalies.add("outOfOrder(" + expected + "," + received + ")");
          }

          @Override
          public void eventsMissed(long firstMissing, long lastMissing) {
            sequenceAnomalies.add("missed(" + firstMissing + "," + lastMissing + ")");
          }

          @Override
          public void duplicateEventIgnored(long sequenceNumber) {
            sequenceAnomalies.add("duplicate(" + sequenceNumber + ")");
          }
        });
    client.sendSignOnRequest();
    root = new DynamicNode("root", ROOT);
    item = new DynamicNode("item", ITEM);
    sub = new DynamicNode("sub", ITEM);
    item.addChild(SUB, sub);
    root.addChild(ITEMS, item);
    client.monitorPartition(root);
  }

  @BeforeEach
  public void setup() {
    channel = prepareChannel();
    prepareClient(new DeltaClient(channel, "client", "repo"));
  }

  private static PropertyChanged nameChanged(int sequenceNumber, String nodeId, String value) {
    return new PropertyChanged(sequenceNumber, nodeId, NAME_MP, value, null);
  }

  private static <T extends BaseDeltaEvent<?>> T from(T event, String participation, String cmd) {
    event.addSource(new CommandSource(participation, cmd));
    return event;
  }

  private String lastCommandId() {
    return commands.get(commands.size() - 1).commandId;
  }

  //
  // Sequence numbers
  //

  @Test
  public void eventsAreAppliedInOrderOfSequenceNumber() {
    client.receiveEvent(nameChanged(2, "item", "second"));
    assertNull(item.getPropertyValue(NAME));
    assertEquals(1, client.getBufferedEventsCount());
    assertEquals(0, client.getLastSequenceNumber());
    assertEquals(List.of("outOfOrder(1,2)"), sequenceAnomalies);

    client.receiveEvent(nameChanged(1, "item", "first"));
    assertEquals("second", item.getPropertyValue(NAME));
    assertEquals(0, client.getBufferedEventsCount());
    assertEquals(2, client.getLastSequenceNumber());
  }

  @Test
  public void duplicateEventsAreIgnored() {
    client.receiveEvent(nameChanged(1, "item", "a"));
    client.receiveEvent(nameChanged(2, "item", "b"));
    client.receiveEvent(nameChanged(1, "item", "c"));
    assertEquals("b", item.getPropertyValue(NAME));
    assertEquals(List.of("duplicate(1)"), sequenceAnomalies);

    // A duplicate of an event already buffered is ignored too
    client.receiveEvent(nameChanged(4, "item", "d"));
    client.receiveEvent(nameChanged(4, "item", "e"));
    assertEquals(1, client.getBufferedEventsCount());
    assertEquals(List.of("duplicate(1)", "outOfOrder(3,4)", "duplicate(4)"), sequenceAnomalies);
  }

  @Test
  public void eventsWithSequenceNumberZeroAreProcessedOutsideTheSequence() {
    client.receiveEvent(nameChanged(1, "item", "a"));
    ErrorEventReceivedException e =
        assertThrows(
            ErrorEventReceivedException.class,
            () ->
                client.receiveEvent(
                    new ErrorEvent(0, StandardErrorCode.INVALID_PARTICIPATION, "signed off")));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, e.getCode());
    assertEquals(1, client.getLastSequenceNumber());
    assertTrue(sequenceAnomalies.isEmpty(), sequenceAnomalies.toString());
  }

  @Test
  public void missingEventsAreReportedWhenTheBufferIsFull() {
    client.setMaxBufferedEvents(2);
    client.receiveEvent(nameChanged(3, "item", "c"));
    client.receiveEvent(nameChanged(4, "item", "d"));
    assertNull(item.getPropertyValue(NAME));
    assertEquals(2, client.getBufferedEventsCount());

    client.receiveEvent(nameChanged(6, "item", "f"));
    assertEquals(
        List.of(
            "outOfOrder(1,3)", "outOfOrder(1,4)", "outOfOrder(1,6)", "missed(1,2)", "missed(5,5)"),
        sequenceAnomalies);
    assertEquals("f", item.getPropertyValue(NAME));
    assertEquals(6, client.getLastSequenceNumber());
    assertEquals(0, client.getBufferedEventsCount());

    // A late event is now ignored
    client.receiveEvent(nameChanged(5, "item", "e"));
    assertEquals("f", item.getPropertyValue(NAME));
  }

  @Test
  public void missingEventsCanBeSkippedExplicitly() {
    client.receiveEvent(nameChanged(3, "item", "c"));
    client.skipMissingEvents();
    assertEquals(List.of("outOfOrder(1,3)", "missed(1,2)"), sequenceAnomalies);
    assertEquals("c", item.getPropertyValue(NAME));
    assertEquals(3, client.getLastSequenceNumber());
  }

  @Test
  public void withNoBufferEventsAreNeverWaitedFor() {
    client.setMaxBufferedEvents(0);
    client.receiveEvent(nameChanged(2, "item", "b"));
    assertEquals("b", item.getPropertyValue(NAME));
    assertEquals(List.of("outOfOrder(1,2)", "missed(1,1)"), sequenceAnomalies);
  }

  @Test
  public void compositeEventsAndNoOpsAdvanceTheSequence() {
    client.receiveEvent(new NoOp(1));
    assertEquals(1, client.getLastSequenceNumber());

    // A composite event precedes its parts in the sequence
    List<BaseDeltaEvent<?>> parts =
        Arrays.asList(nameChanged(3, "item", "a"), new NoOp(4), nameChanged(5, "sub", "b"));
    client.receiveEvent(new CompositeEvent(2, parts));
    assertEquals("a", item.getPropertyValue(NAME));
    assertEquals("b", sub.getPropertyValue(NAME));
    assertEquals(5, client.getLastSequenceNumber());

    client.receiveEvent(nameChanged(6, "item", "c"));
    assertEquals("c", item.getPropertyValue(NAME));
    assertEquals(List.of(), sequenceAnomalies);
  }

  @Test
  public void reconnectAsksForTheEventsFollowingTheLastOneProcessed() {
    client.receiveEvent(nameChanged(1, "item", "a"));
    client.receiveEvent(nameChanged(2, "item", "b"));
    client.receiveEvent(nameChanged(3, "item", "c"));

    DeltaClient reconnected = new DeltaClient(prepareChannel(), "client", "repo");
    reconnected.sendReconnectRequest(PARTICIPATION, 0);
    assertEquals(
        0, ((ReconnectRequest) queries.get(queries.size() - 1)).lastReceivedSequenceNumber);

    client.sendReconnectRequest(PARTICIPATION);
    ReconnectRequest request = (ReconnectRequest) queries.get(queries.size() - 1);
    assertEquals(3, request.lastReceivedSequenceNumber);
    assertEquals(PARTICIPATION, request.participationId);
    assertEquals(3, client.getLastSequenceNumber());

    client.receiveEvent(nameChanged(4, "item", "d"));
    assertEquals("d", item.getPropertyValue(NAME));
  }

  @Test
  public void signOnStartsANewSequence() {
    client.receiveEvent(nameChanged(1, "item", "a"));
    client.receiveEvent(nameChanged(3, "item", "c"));
    client.sendSignOnRequest();
    assertEquals(0, client.getLastSequenceNumber());
    assertEquals(0, client.getBufferedEventsCount());
    client.receiveEvent(nameChanged(1, "item", "new"));
    assertEquals("new", item.getPropertyValue(NAME));
  }

  //
  // Origin of the events
  //

  @Test
  public void eventsOfCommandsAlreadyAppliedLocallyAreIgnored() {
    item.setPropertyValue(NAME, "local");
    assertInstanceOf(AddProperty.class, commands.get(0));
    String commandId = lastCommandId();

    // The repository describes the change with a different value: the event is ignored, as the
    // change has already been applied
    client.receiveEvent(from(new PropertyAdded(1, "item", NAME_MP, "x"), PARTICIPATION, commandId));
    assertEquals("local", item.getPropertyValue(NAME));
    assertEquals(1, client.getLastSequenceNumber());
  }

  @Test
  public void eventsWithMixedOriginAreApplied() {
    item.setPropertyValue(NAME, "local");
    String commandId = lastCommandId();

    // The repository merged our command with the one of another participation
    PropertyChanged merged =
        from(nameChanged(1, "item", "merged"), PARTICIPATION, commandId)
            .addSource(new CommandSource(OTHER_PARTICIPATION, "cmd-x"));
    client.receiveEvent(merged);
    assertEquals("merged", item.getPropertyValue(NAME));
  }

  @Test
  public void eventsOfOtherParticipationsAreApplied() {
    client.receiveEvent(from(nameChanged(1, "item", "remote"), OTHER_PARTICIPATION, "cmd-1"));
    assertEquals("remote", item.getPropertyValue(NAME));
  }

  @Test
  public void eventsOfExplicitlySentCommandsAreApplied() {
    client.sendSetPropertyCommand("item", NAME_MP, "explicit", false);
    assertInstanceOf(AddProperty.class, commands.get(0));
    // The command did not change the local nodes: the change is applied when the event arrives
    assertNull(item.getPropertyValue(NAME));

    client.receiveEvent(
        from(new PropertyAdded(1, "item", NAME_MP, "explicit"), PARTICIPATION, lastCommandId()));
    assertEquals("explicit", item.getPropertyValue(NAME));
  }

  @Test
  public void errorEventsOfOwnCommandsAreDelivered() {
    item.setPropertyValue(NAME, "local");
    String commandId = lastCommandId();

    ErrorEventReceivedException e =
        assertThrows(
            ErrorEventReceivedException.class,
            () ->
                client.receiveEvent(
                    from(
                        new ErrorEvent(1, StandardErrorCode.UNKNOWN_NODE, "unknown"),
                        PARTICIPATION,
                        commandId)));
    assertEquals(StandardErrorCode.UNKNOWN_NODE.code, e.getCode());
    // The sequence advanced anyway
    assertEquals(1, client.getLastSequenceNumber());
    client.receiveEvent(nameChanged(2, "item", "next"));
    assertEquals("next", item.getPropertyValue(NAME));
  }

  @Test
  public void errorEventsCanBeHandledBySubclasses() {
    List<ErrorEvent> errors = new ArrayList<>();
    prepareClient(
        new DeltaClient(prepareChannel(), "client", "repo") {
          @Override
          protected void onErrorEvent(@NotNull ErrorEvent event) {
            errors.add(event);
          }
        });
    item.setPropertyValue(NAME, "local");
    String commandId = lastCommandId();
    ErrorEvent error =
        from(
            new ErrorEvent(1, StandardErrorCode.UNKNOWN_NODE, "unknown"), PARTICIPATION, commandId);
    // Error events are reported also within composite events
    ErrorEvent nested = new ErrorEvent(3, StandardErrorCode.UNKNOWN_NODE, "nested");
    client.receiveEvent(error);
    client.receiveEvent(new CompositeEvent(2, List.of(nested)));
    assertEquals(Arrays.asList(error, nested), errors);
  }

  //
  // Commands sent
  //

  @Test
  public void unsettingAPropertySendsDeleteProperty() {
    item.setPropertyValue(NAME, "a");
    item.setPropertyValue(NAME, "b");
    item.setPropertyValue(NAME, null);
    // Unsetting a property which is not set does not change anything
    item.setPropertyValue(NAME, null);
    assertEquals(3, commands.size());
    assertInstanceOf(AddProperty.class, commands.get(0));
    assertInstanceOf(ChangeProperty.class, commands.get(1));
    DeleteProperty deleteProperty = assertInstanceOf(DeleteProperty.class, commands.get(2));
    assertEquals("item", deleteProperty.node);
    assertEquals(NAME_MP, deleteProperty.property);

    client.sendSetPropertyCommand("item", NAME_MP, null, true);
    client.sendSetPropertyCommand("item", NAME_MP, null, false);
    assertInstanceOf(DeleteProperty.class, commands.get(3));
    assertInstanceOf(DeleteProperty.class, commands.get(4));
  }

  //
  // Events
  //

  @Test
  public void referencesWithOnlyResolveInfoAreSupported() {
    MetaPointer refs = REFS.toMetaPointer();
    client.receiveEvent(new ReferenceAdded(1, "item", refs, 0, null, "some-name"));
    assertEquals(List.of(new ReferenceValue(null, "some-name")), item.getReferenceValues(REFS));

    client.receiveEvent(
        new ReferenceChanged(2, "item", refs, 0, null, "other-name", null, "some-name"));
    assertEquals(List.of(new ReferenceValue(null, "other-name")), item.getReferenceValues(REFS));

    client.receiveEvent(new ReferenceChanged(3, "item", refs, 0, "sub", null, null, "other-name"));
    ReferenceValue value = item.getReferenceValues(REFS).get(0);
    assertEquals("sub", value.getReferredID());
    assertNull(value.getResolveInfo());
  }

  @Test
  public void deletedChildrenAreNotMonitoredAnymore() {
    client.receiveEvent(
        new ChildDeleted(1, "root", "item", List.of("sub"), 0, ITEMS.toMetaPointer()));
    assertEquals(List.of(), root.getChildren(ITEMS));

    client.receiveEvent(nameChanged(2, "item", "x"));
    client.receiveEvent(nameChanged(3, "sub", "y"));
    assertNull(item.getPropertyValue(NAME));
    assertNull(sub.getPropertyValue(NAME));

    // A deletion already applied (e.g. as part of an event with mixed origin) is not applied twice
    DynamicNode other = new DynamicNode("other", ITEM);
    root.addChild(ITEMS, other);
    client.receiveEvent(
        new ChildDeleted(4, "root", "item", List.of("sub"), 0, ITEMS.toMetaPointer()));
    assertEquals(List.of(other), root.getChildren(ITEMS));
  }

  @Test
  public void classifierChangesOfTypedInstancesAreDelegatedToAnOverridableHook() {
    Language language = new Language("L", "l-id", "l-key", "1");
    Concept concept = new Concept(language, "C", "c-id", "c-key");
    language.addElement(concept);
    MetaPointer conceptMp = MetaPointer.get("LionCore-M3", "2024.1", "Concept");
    MetaPointer interfaceMp = MetaPointer.get("LionCore-M3", "2024.1", "Interface");

    client.monitorPartition(language);
    UnsupportedOperationException e =
        assertThrows(
            UnsupportedOperationException.class,
            () -> client.receiveEvent(new ClassifierChanged(1, "c-id", interfaceMp, conceptMp)));
    assertTrue(e.getMessage().contains("c-id"), e.getMessage());

    List<ClassifierInstance<?>> changed = new ArrayList<>();
    prepareClient(
        new DeltaClient(prepareChannel(), "client", "repo") {
          @Override
          protected void onClassifierChangedForTypedInstance(
              @NotNull ClassifierInstance<?> instance, @NotNull ClassifierChanged event) {
            changed.add(instance);
          }
        });
    client.monitorPartition(language);
    client.receiveEvent(new ClassifierChanged(1, "c-id", interfaceMp, conceptMp));
    assertEquals(List.of(concept), changed);
  }
}
