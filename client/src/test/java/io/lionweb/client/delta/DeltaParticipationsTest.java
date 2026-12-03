package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.DeltaQuery;
import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.client.delta.messages.commands.children.AddChild;
import io.lionweb.client.delta.messages.commands.children.MoveChildFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.commands.partitions.AddPartition;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.children.ChildAdded;
import io.lionweb.client.delta.messages.events.children.ChildMovedFromContainmentInOtherParent;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.queries.ErrorResponse;
import io.lionweb.client.delta.messages.queries.ListAndSubscribePartitionsRequest;
import io.lionweb.client.delta.messages.queries.ListAndSubscribePartitionsResponse;
import io.lionweb.client.delta.messages.queries.participations.ReconnectRequest;
import io.lionweb.client.delta.messages.queries.participations.ReconnectResponse;
import io.lionweb.client.delta.messages.queries.participations.SignOffRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOffResponse;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsRequest;
import io.lionweb.client.inmemory.InMemoryServer;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests the participations of the in-memory delta server: the participation is bound to the
 * connection (the channel), events are routed to the sender and to the subscribers, and each
 * participation has its own sequence numbers.
 */
public class DeltaParticipationsTest extends AbstractDeltaProtocolTest {

  private static final MetaPointer PART = MetaPointer.get("p-lang", "1", "Partition");
  private static final MetaPointer ITEM = MetaPointer.get("p-lang", "1", "Item");
  private static final MetaPointer CH = MetaPointer.get("p-lang", "1", "children");
  private static final MetaPointer NAME = MetaPointer.get("p-lang", "1", "name");

  /** A low-level participant, on its own channel, recording the events it receives. */
  private static class Participant implements DeltaEventReceiver {
    final @NotNull DeltaChannel channel;
    final @NotNull String clientId;
    @Nullable String participationId;
    final List<DeltaEvent> events = new ArrayList<>();

    Participant(@NotNull DeltaChannel channel, @NotNull String clientId) {
      this.channel = channel;
      this.clientId = clientId;
      channel.registerEventReceiver(this);
    }

    Participant signOn() {
      participationId =
          assertInstanceOf(
                  SignOnResponse.class,
                  channel.sendQuery(
                      queryId ->
                          new SignOnRequest(
                              queryId, DeltaProtocolVersion.v2026_1, clientId, REPOSITORY_ID)))
              .participationId;
      return this;
    }

    DeltaQueryResponse query(Function<String, DeltaQuery> producer) {
      return channel.sendQuery(producer);
    }

    void send(Function<String, DeltaCommand> producer) {
      channel.sendCommand(Objects.requireNonNull(participationId), producer);
    }

    void subscribe(String partition) {
      query(queryId -> new SubscribeToPartitionContentsRequest(queryId, partition));
    }

    List<Integer> sequenceNumbers() {
      return events.stream()
          .map(e -> ((BaseDeltaEvent<?>) e).sequenceNumber)
          .collect(Collectors.toList());
    }

    @Override
    public void receiveEvent(@NotNull DeltaEvent event) {
      events.add(event);
    }

    @Override
    public @Nullable String getParticipationId() {
      return participationId;
    }
  }

  private InMemoryServer server;

  /** Prepares the partitions p, with p.children = [c1, c2], and q, with q.children = [d1]. */
  @BeforeEach
  public void prepare() {
    server = createServerWithRepository();
    server.createPartitionFromChunk(
        REPOSITORY_ID, List.of(node("p", PART, null), node("q", PART, null)));
    server.store(
        REPOSITORY_ID,
        List.of(
            node("p", PART, null, "c1", "c2"),
            node("c1", ITEM, "p"),
            node("c2", ITEM, "p"),
            node("q", PART, null, "d1"),
            node("d1", ITEM, "q")));
  }

  private static SerializedClassifierInstance node(
      String id, MetaPointer classifier, String parent, String... children) {
    SerializedClassifierInstance node = new SerializedClassifierInstance(id, classifier);
    node.setParentNodeID(parent);
    // ChangeProperty requires the property to be set
    node.setPropertyValue(NAME, id);
    for (String child : children) {
      node.addChild(CH, child);
    }
    return node;
  }

  private static SerializationChunk chunk(SerializedClassifierInstance... nodes) {
    return SerializationChunk.fromNodes(LionWebVersion.v2024_1, Arrays.asList(nodes));
  }

  private Participant participant(String clientId) {
    return new Participant(prepareChannel(server), clientId).signOn();
  }

  private static Function<String, DeltaCommand> rename(String node, String name) {
    return commandId -> new ChangeProperty(commandId, node, NAME, name);
  }

  //
  // Routing
  //

  @Test
  public void theSenderReceivesTheEventsOfItsOwnCommandsEvenIfNotSubscribed() {
    Participant sender = participant("sender");
    Participant subscriber = participant("subscriber");
    subscriber.subscribe("p");
    Participant notSubscribed = participant("not-subscribed");
    Participant subscribedToOther = participant("other");
    subscribedToOther.subscribe("q");

    sender.send(rename("c1", "A"));

    PropertyChanged own = assertInstanceOf(PropertyChanged.class, sender.events.get(0));
    assertEquals(1, sender.events.size());
    assertEquals(sender.participationId, own.originCommands.get(0).participationId);
    assertEquals(1, subscriber.events.size());
    assertInstanceOf(PropertyChanged.class, subscriber.events.get(0));
    assertEquals(0, notSubscribed.events.size());
    assertEquals(0, subscribedToOther.events.size());
  }

  @Test
  public void aSubscribedSenderReceivesItsEventsOnlyOnce() {
    Participant sender = participant("sender");
    sender.subscribe("p");
    sender.send(rename("c1", "A"));
    assertEquals(1, sender.events.size());
  }

  @Test
  public void errorEventsAreSentOnlyToTheSender() {
    Participant sender = participant("sender");
    Participant subscriber = participant("subscriber");
    subscriber.subscribe("p");

    sender.send(commandId -> new AddChild(commandId, "p", chunk(node("c1", ITEM, "p")), CH, 0));

    assertEquals(1, sender.events.size());
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, sender.events.get(0));
    assertEquals(StandardErrorCode.NODE_ALREADY_EXISTS.code, error.errorCode);
    assertEquals(0, subscriber.events.size());
  }

  @Test
  public void anEventConcerningTwoPartitionsIsReceivedOnceByEachSubscriber() {
    Participant sender = participant("sender");
    Participant both = participant("both");
    both.subscribe("p");
    both.subscribe("q");
    Participant onlyQ = participant("only-q");
    onlyQ.subscribe("q");

    sender.send(
        commandId ->
            new MoveChildFromContainmentInOtherParent(commandId, "q", CH, 0, "p", CH, 0, "c1"));

    assertEquals(1, sender.events.size());
    assertInstanceOf(ChildMovedFromContainmentInOtherParent.class, sender.events.get(0));
    assertEquals(1, both.events.size());
    assertEquals(1, onlyQ.events.size());
  }

  @Test
  public void theCreatorOfAPartitionReceivesPartitionAddedAndItsLaterEvents() {
    Participant creator = participant("creator");
    Participant other = participant("other");

    creator.send(commandId -> new AddPartition(commandId, chunk(node("r", PART, null))));
    assertEquals(1, creator.events.size());
    assertInstanceOf(PartitionAdded.class, creator.events.get(0));
    assertEquals(0, other.events.size());

    // The creator is subscribed to the new partition
    other.send(commandId -> new AddChild(commandId, "r", chunk(node("r1", ITEM, "r")), CH, 0));
    assertEquals(2, creator.events.size());
    assertInstanceOf(ChildAdded.class, creator.events.get(1));
  }

  //
  // Sequence numbers
  //

  @Test
  public void sequenceNumbersArePerParticipationStartAtOneAndHaveNoGaps() {
    Participant a = participant("a");
    Participant b = participant("b");
    b.subscribe("q");

    a.send(rename("c1", "1")); // a only
    a.send(rename("d1", "2")); // a and b
    b.send(rename("c2", "3")); // b only
    a.send(rename("c1", "4")); // a only
    b.send(rename("d1", "5")); // b only: a is not subscribed to q
    a.send(commandId -> new AddChild(commandId, "p", chunk(node("c1", ITEM, "p")), CH, 0)); // error

    assertEquals(List.of(1, 2, 3, 4), a.sequenceNumbers());
    assertEquals(List.of(1, 2, 3), b.sequenceNumbers());
  }

  @Test
  public void eventsAreNotNumberedWhileTheParticipationIsDisconnected() {
    Participant a = participant("a");
    a.subscribe("p");
    Participant b = participant("b");
    b.send(rename("c1", "x"));
    assertEquals(List.of(1), a.sequenceNumbers());

    server.unmonitorDeltaChannel(a.channel);
    b.send(rename("c1", "y"));
    b.send(rename("c1", "z"));
    assertEquals(List.of(1), a.sequenceNumbers());

    // Reconnect on a new channel: the subscription is kept and the numbering continues
    Participant resumed = new Participant(prepareChannel(server), "a");
    ReconnectResponse response =
        assertInstanceOf(
            ReconnectResponse.class,
            resumed.query(
                queryId ->
                    new ReconnectRequest(
                        queryId,
                        DeltaProtocolVersion.v2026_1,
                        "a",
                        REPOSITORY_ID,
                        a.participationId,
                        1)));
    assertEquals(1, response.lastSentSequenceNumber);
    resumed.participationId = a.participationId;
    b.send(rename("c1", "w"));
    assertEquals(List.of(2), resumed.sequenceNumbers());
  }

  //
  // Participations bound to the connection
  //

  @Test
  public void reconnectMovesTheParticipationToTheNewConnection() {
    Participant original = participant("client");
    original.subscribe("p");
    Participant other = participant("other");
    other.send(rename("c1", "x"));
    assertEquals(1, original.events.size());

    // The client reconnects on a new channel, while the old one is still open
    Participant resumed = new Participant(prepareChannel(server), "client");
    DeltaQueryResponse response =
        resumed.query(
            queryId ->
                new ReconnectRequest(
                    queryId,
                    DeltaProtocolVersion.v2026_1,
                    "client",
                    REPOSITORY_ID,
                    original.participationId,
                    1));
    assertEquals(1, assertInstanceOf(ReconnectResponse.class, response).lastSentSequenceNumber);
    resumed.participationId = original.participationId;

    other.send(rename("c1", "y"));
    assertEquals(1, original.events.size());
    assertEquals(List.of(2), resumed.sequenceNumbers());

    // The old connection is not bound to the participation anymore
    original.send(rename("c1", "z"));
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, original.events.get(1));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
    assertEquals(
        "y", server.retrieve(REPOSITORY_ID, List.of("c1"), 0).get(0).getPropertyValue(NAME));
  }

  @Test
  public void reconnectMustMatchTheClientOfTheParticipation() {
    Participant original = participant("client");
    DeltaQueryResponse response =
        prepareChannel(server)
            .sendQuery(
                queryId ->
                    new ReconnectRequest(
                        queryId,
                        DeltaProtocolVersion.v2026_1,
                        "another-client",
                        REPOSITORY_ID,
                        original.participationId,
                        0));
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
  }

  @Test
  public void reconnectToAnUnknownRepositoryIsRejected() {
    Participant original = participant("client");
    DeltaQueryResponse response =
        prepareChannel(server)
            .sendQuery(
                queryId ->
                    new ReconnectRequest(
                        queryId,
                        DeltaProtocolVersion.v2026_1,
                        "client",
                        "unknown-repo",
                        original.participationId,
                        0));
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals(StandardErrorCode.UNKNOWN_REPOSITORY.code, error.errorCode);
  }

  @Test
  public void commandsWithAParticipationNotBoundToTheConnectionAreRejected() {
    Participant a = participant("a");
    Participant b = participant("b");
    // a's channel, but b's participation id
    a.channel.sendCommand(Objects.requireNonNull(b.participationId), rename("c1", "x"));
    assertEquals(1, a.events.size());
    ErrorEvent error = assertInstanceOf(ErrorEvent.class, a.events.get(0));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
    assertEquals(1, error.sequenceNumber);
    assertEquals(0, b.events.size());
    assertEquals(
        "c1", server.retrieve(REPOSITORY_ID, List.of("c1"), 0).get(0).getPropertyValue(NAME));
  }

  @Test
  public void signOffEndsTheParticipationOfTheConnection() {
    Participant a = participant("a");
    Participant b = participant("b");
    b.subscribe("p");
    assertInstanceOf(SignOffResponse.class, a.query(SignOffRequest::new));
    // b is still active
    a.participationId = null;
    Participant c = participant("c");
    c.send(rename("c1", "x"));
    assertEquals(1, b.events.size());
    // Signing off again fails
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, a.query(SignOffRequest::new));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
  }

  @Test
  public void theParticipationIdBoundToAChannelIsExposed() {
    Participant a = participant("a");
    assertEquals(a.participationId, server.getParticipationId(a.channel));
    assertEquals("a", server.getClientId(a.channel));
    a.query(SignOffRequest::new);
    assertNull(server.getParticipationId(a.channel));
  }

  //
  // SignOn validation
  //

  @Test
  public void signOnWithAnUnsupportedProtocolVersionIsRejected() {
    // An unknown version is read as null
    DeltaQuery signOn =
        (DeltaQuery)
            new DeltaMessageSerialization()
                .deserialize(
                    "{\"messageKind\":\"SignOnRequest\",\"queryId\":\"q-1\","
                        + "\"deltaProtocolVersion\":\"1999.1\",\"clientId\":\"c\","
                        + "\"repositoryId\":\""
                        + REPOSITORY_ID
                        + "\",\"additionalInfos\":[]}");
    DeltaQueryResponse response = prepareChannel(server).sendQuery(queryId -> signOn);
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals("q-1", error.queryId);
    assertEquals(StandardErrorCode.UNSUPPORTED_PROTOCOL_VERSION.code, error.errorCode);
  }

  @Test
  public void signOnToAnUnknownRepositoryIsRejected() {
    DeltaQueryResponse response =
        prepareChannel(server)
            .sendQuery(
                queryId ->
                    new SignOnRequest(queryId, DeltaProtocolVersion.v2026_1, "c", "unknown-repo"));
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals(StandardErrorCode.UNKNOWN_REPOSITORY.code, error.errorCode);
    assertNotNull(error.message);
  }

  //
  // ListAndSubscribePartitions
  //

  @Test
  public void listAndSubscribeReturnsTheFullContentAndSubscribes() {
    Participant a = participant("a");
    ListAndSubscribePartitionsResponse response =
        assertInstanceOf(
            ListAndSubscribePartitionsResponse.class,
            a.query(ListAndSubscribePartitionsRequest::new));
    assertEquals(
        Set.of("p", "c1", "c2", "q", "d1"),
        response.partitions.getClassifierInstances().stream()
            .map(SerializedClassifierInstance::getID)
            .collect(Collectors.toSet()));
    assertFalse(response.split);

    Participant b = participant("b");
    b.send(rename("c1", "x"));
    b.send(rename("d1", "y"));
    assertEquals(2, a.events.size());
  }
}
