package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.DeltaQuery;
import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.events.partitions.PartitionDeleted;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.queries.ErrorResponse;
import io.lionweb.client.delta.messages.queries.InformAboutChangingPartitionsRequest;
import io.lionweb.client.delta.messages.queries.InformAboutChangingPartitionsResponse;
import io.lionweb.client.delta.messages.queries.ListAndSubscribePartitionsRequest;
import io.lionweb.client.delta.messages.queries.participations.ReconnectRequest;
import io.lionweb.client.delta.messages.queries.participations.ReconnectResponse;
import io.lionweb.client.delta.messages.queries.participations.SignOffRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToChangingPartitionsRequest;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToChangingPartitionsResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsRequest;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.UnsubscribeFromPartitionContentsRequest;
import io.lionweb.client.delta.messages.queries.subscriptions.UnsubscribeFromPartitionContentsResponse;
import io.lionweb.client.inmemory.InMemoryServer;
import io.lionweb.language.Concept;
import io.lionweb.language.Language;
import io.lionweb.language.Property;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Tests the subscription and reconnection handling of the in-memory delta server. */
public class DeltaSubscriptionsTest extends AbstractDeltaProtocolTest {

  /**
   * A low-level participant, which sends queries directly on its own channel and records the events
   * it receives.
   */
  private static class RecordingParticipant implements DeltaEventReceiver {
    private final @NotNull DeltaChannel channel;
    private @Nullable String participationId;
    private final @NotNull List<DeltaEvent> events = new ArrayList<>();

    RecordingParticipant(@NotNull DeltaChannel channel) {
      this.channel = channel;
      channel.registerEventReceiver(this);
    }

    void signOn() {
      SignOnResponse response =
          (SignOnResponse)
              channel.sendQuery(
                  queryId ->
                      new SignOnRequest(
                          queryId, DeltaProtocolVersion.v2026_1, "recorder", REPOSITORY_ID));
      participationId = response.participationId;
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

  @Test
  public void eventsAreOnlySentToParticipationsSubscribedToThePartition() {
    InMemoryServer server = createServerWithRepository();
    Language langA = new Language("Language A", "lang-a", "lang-a-key");
    Language langB = new Language("Language B", "lang-b", "lang-b-key");
    server.createPartition("MyRepo", langA, serialization());
    server.createPartition("MyRepo", langB, serialization());

    DeltaClient client = new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID);
    client.sendSignOnRequest();
    client.monitorPartition(langA);

    RecordingParticipant recorder = new RecordingParticipant(prepareChannel(server));
    recorder.signOn();
    DeltaQueryResponse subscribeResponse =
        recorder.channel.sendQuery(
            queryId -> new SubscribeToPartitionContentsRequest(queryId, "lang-b"));
    assertInstanceOf(SubscribeToPartitionContentsResponse.class, subscribeResponse);

    // The recorder is not subscribed to lang-a, so it does not receive its events
    langA.setName("Language A1");
    assertEquals(0, recorder.events.size());

    // Once subscribed to lang-a, it receives its events
    recorder.channel.sendQuery(
        queryId -> new SubscribeToPartitionContentsRequest(queryId, "lang-a"));
    langA.setName("Language A2");
    assertEquals(1, recorder.events.size());
    PropertyChanged event = assertInstanceOf(PropertyChanged.class, recorder.events.get(0));
    assertEquals("lang-a", event.node);
    assertEquals("Language A2", event.newValue);

    // After unsubscribing, it does not receive them anymore
    DeltaQueryResponse unsubscribeResponse =
        recorder.channel.sendQuery(
            queryId -> new UnsubscribeFromPartitionContentsRequest(queryId, "lang-a"));
    assertInstanceOf(UnsubscribeFromPartitionContentsResponse.class, unsubscribeResponse);
    langA.setName("Language A3");
    assertEquals(1, recorder.events.size());
  }

  @Test
  public void subscribingRequiresAnActiveParticipation() {
    InMemoryServer server = createServerWithRepository();
    server.createPartition(
        "MyRepo", new Language("Language A", "lang-a", "lang-a-key"), serialization());
    DeltaChannel channel = prepareChannel(server);

    DeltaQueryResponse response =
        channel.sendQuery(queryId -> new SubscribeToPartitionContentsRequest(queryId, "lang-a"));
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);

    response = channel.sendQuery(ListAndSubscribePartitionsRequest::new);
    error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
  }

  @Test
  public void subscribingToAnUnknownPartitionIsRejected() {
    InMemoryServer server = createServerWithRepository();
    RecordingParticipant recorder = new RecordingParticipant(prepareChannel(server));
    recorder.signOn();

    DeltaQueryResponse response =
        recorder.channel.sendQuery(
            queryId -> new SubscribeToPartitionContentsRequest(queryId, "unknown"));
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals(StandardErrorCode.UNKNOWN_NODE.code, error.errorCode);
  }

  @Test
  public void partitionEventsAreOnlySentToParticipationsSubscribedToChangingPartitions() {
    InMemoryServer server = createServerWithRepository();

    DeltaClient client = new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID);
    client.sendSignOnRequest();

    RecordingParticipant subscribed = new RecordingParticipant(prepareChannel(server));
    subscribed.signOn();
    assertInstanceOf(
        SubscribeToChangingPartitionsResponse.class,
        subscribed.channel.sendQuery(
            queryId -> new SubscribeToChangingPartitionsRequest(queryId, true, true)));

    // ListAndSubscribePartitions subscribes only to the existing partitions
    RecordingParticipant listed = new RecordingParticipant(prepareChannel(server));
    listed.signOn();
    listed.channel.sendQuery(ListAndSubscribePartitionsRequest::new);

    RecordingParticipant notSubscribed = new RecordingParticipant(prepareChannel(server));
    notSubscribed.signOn();

    client.sendAddPartitionCommand(new Language("New Language", "new-lang", "new-lang-key"));

    assertEquals(1, subscribed.events.size());
    assertInstanceOf(PartitionAdded.class, subscribed.events.get(0));
    assertEquals(0, listed.events.size());
    assertEquals(0, notSubscribed.events.size());
  }

  @Test
  public void subscribingToChangingPartitionsSubscribesToTheNewPartitions() {
    InMemoryServer server = createServerWithRepository();
    DeltaClient client = new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID);
    client.sendSignOnRequest();

    RecordingParticipant creationOnly = new RecordingParticipant(prepareChannel(server));
    creationOnly.signOn();
    creationOnly.channel.sendQuery(
        queryId -> new SubscribeToChangingPartitionsRequest(queryId, true, false));

    Language language = new Language("New Language", "new-lang", "new-lang-key");
    client.sendAddPartitionCommand(language);
    assertEquals(1, creationOnly.events.size());
    PartitionAdded added = assertInstanceOf(PartitionAdded.class, creationOnly.events.get(0));
    assertEquals("new-lang", added.newPartition.getClassifierInstances().get(0).getID());

    // Subscribed to the new partition: it receives the changes to its contents
    Language copy =
        (Language) server.retrieveAsClassifierInstance("MyRepo", "new-lang", serialization());
    client.monitorPartition(copy);
    copy.setName("Renamed");
    assertEquals(2, creationOnly.events.size());
    assertInstanceOf(PropertyChanged.class, creationOnly.events.get(1));

    // Not following deletions, but subscribed to the partition: it receives its deletion
    client.sendDeletePartitionCommand("new-lang");
    assertEquals(3, creationOnly.events.size());
    assertInstanceOf(PartitionDeleted.class, creationOnly.events.get(2));
  }

  @Test
  public void deletionOfPartitionsCanBeFollowedWithoutCreation() {
    InMemoryServer server = createServerWithRepository();
    server.createPartition(
        "MyRepo", new Language("Language A", "lang-a", "lang-a-key"), serialization());
    DeltaClient client = new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID);
    client.sendSignOnRequest();

    RecordingParticipant deletionOnly = new RecordingParticipant(prepareChannel(server));
    deletionOnly.signOn();
    deletionOnly.channel.sendQuery(
        queryId -> new SubscribeToChangingPartitionsRequest(queryId, false, true));

    client.sendAddPartitionCommand(new Language("New Language", "new-lang", "new-lang-key"));
    assertEquals(0, deletionOnly.events.size());

    client.sendDeletePartitionCommand("lang-a");
    assertEquals(1, deletionOnly.events.size());
    PartitionDeleted deleted = assertInstanceOf(PartitionDeleted.class, deletionOnly.events.get(0));
    assertEquals("lang-a", deleted.deletedPartition);

    // A later request replaces the previous one
    deletionOnly.channel.sendQuery(
        queryId -> new SubscribeToChangingPartitionsRequest(queryId, false, false));
    client.sendDeletePartitionCommand("new-lang");
    assertEquals(1, deletionOnly.events.size());
  }

  @Test
  public void informAboutChangingPartitionsSendsTheNewPartitionsUpToTheDepthLimit() {
    InMemoryServer server = createServerWithRepository();
    DeltaClient client = new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID);
    client.sendSignOnRequest();

    RecordingParticipant informed = new RecordingParticipant(prepareChannel(server));
    informed.signOn();
    assertInstanceOf(
        InformAboutChangingPartitionsResponse.class,
        informed.channel.sendQuery(
            queryId -> new InformAboutChangingPartitionsRequest(queryId, true, true, 1)));

    Language language = new Language("New Language", "new-lang", "new-lang-key");
    Concept concept = new Concept(language, "C", "concept-c", "concept-c-key");
    language.addElement(concept);
    Property property = Property.createRequired("p", null, "property-p");
    property.setKey("property-p-key");
    concept.addFeature(property);
    client.sendAddPartitionCommand(language);

    assertEquals(1, informed.events.size());
    PartitionAdded added = assertInstanceOf(PartitionAdded.class, informed.events.get(0));
    List<String> ids = new ArrayList<>();
    added.newPartition.getClassifierInstances().forEach(n -> ids.add(n.getID()));
    // The partition and its children, not the grandchildren
    assertTrue(ids.contains("new-lang"));
    assertTrue(ids.contains("concept-c"));
    assertFalse(ids.contains("property-p"));

    // Not subscribed to the new partition
    client.monitorPartition(language);
    language.setName("Renamed");
    assertEquals(1, informed.events.size());

    // Deletion is followed too
    client.sendDeletePartitionCommand("new-lang");
    assertEquals(2, informed.events.size());
    assertInstanceOf(PartitionDeleted.class, informed.events.get(1));
  }

  @Test
  public void informAboutAndSubscribeToChangingPartitionsCannotBeMixed() {
    InMemoryServer server = createServerWithRepository();
    RecordingParticipant recorder = new RecordingParticipant(prepareChannel(server));
    recorder.signOn();

    recorder.channel.sendQuery(
        queryId -> new InformAboutChangingPartitionsRequest(queryId, true, false, 0));
    ErrorResponse error =
        assertInstanceOf(
            ErrorResponse.class,
            recorder.channel.sendQuery(
                queryId -> new SubscribeToChangingPartitionsRequest(queryId, true, true)));
    assertEquals(
        StandardErrorCode.MIXED_INFORM_ABOUT_AND_SUBSCRIBE_TO_CHANGING_PARTITIONS.code,
        error.errorCode);

    // Once disabled, the other mode can be used
    recorder.channel.sendQuery(
        queryId -> new InformAboutChangingPartitionsRequest(queryId, false, false, 0));
    assertInstanceOf(
        SubscribeToChangingPartitionsResponse.class,
        recorder.channel.sendQuery(
            queryId -> new SubscribeToChangingPartitionsRequest(queryId, true, true)));
    error =
        assertInstanceOf(
            ErrorResponse.class,
            recorder.channel.sendQuery(
                queryId -> new InformAboutChangingPartitionsRequest(queryId, true, true, 2)));
    assertEquals(
        StandardErrorCode.MIXED_INFORM_ABOUT_AND_SUBSCRIBE_TO_CHANGING_PARTITIONS.code,
        error.errorCode);
  }

  @Test
  public void changingPartitionsQueriesRequireAnActiveParticipation() {
    InMemoryServer server = createServerWithRepository();
    DeltaChannel channel = prepareChannel(server);
    ErrorResponse error =
        assertInstanceOf(
            ErrorResponse.class,
            channel.sendQuery(
                queryId -> new SubscribeToChangingPartitionsRequest(queryId, true, true)));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
    error =
        assertInstanceOf(
            ErrorResponse.class,
            channel.sendQuery(
                queryId -> new InformAboutChangingPartitionsRequest(queryId, true, true, 0)));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, error.errorCode);
  }

  @Test
  public void deltaClientCanFollowChangingPartitions() {
    InMemoryServer server = createServerWithRepository();
    DeltaClient creator = new DeltaClient(prepareChannel(server), "creator", REPOSITORY_ID);
    creator.sendSignOnRequest();

    List<PartitionAdded> added = new ArrayList<>();
    List<PartitionDeleted> deleted = new ArrayList<>();
    DeltaClient follower =
        new DeltaClient(prepareChannel(server), "follower", REPOSITORY_ID) {
          @Override
          protected void onPartitionAdded(@NotNull PartitionAdded event) {
            added.add(event);
          }

          @Override
          protected void onPartitionDeleted(@NotNull PartitionDeleted event) {
            deleted.add(event);
          }
        };
    follower.sendSignOnRequest();
    follower.sendSubscribeToChangingPartitionsRequest(true, true);

    creator.sendAddPartitionCommand(new Language("New Language", "new-lang", "new-lang-key"));
    creator.sendDeletePartitionCommand("new-lang");
    assertEquals(1, added.size());
    assertEquals(1, deleted.size());

    ErrorEventReceivedException e =
        assertThrows(
            ErrorEventReceivedException.class,
            () -> follower.sendInformAboutChangingPartitionsRequest(true, true, 0));
    assertEquals(
        StandardErrorCode.MIXED_INFORM_ABOUT_AND_SUBSCRIBE_TO_CHANGING_PARTITIONS.code,
        e.getCode());
    follower.sendSubscribeToChangingPartitionsRequest(false, false);
    follower.sendInformAboutChangingPartitionsRequest(true, false, 0);
    creator.sendAddPartitionCommand(new Language("Other Language", "other-lang", "other-key"));
    assertEquals(2, added.size());
    assertEquals(1, added.get(1).newPartition.getClassifierInstances().size());
  }

  @Test
  public void creatingAPartitionSubscribesToIt() {
    InMemoryServer server = createServerWithRepository();

    RecordingParticipant creator = new RecordingParticipant(prepareChannel(server));
    creator.signOn();
    Language language = new Language("New Language", "new-lang", "new-lang-key");
    DeltaClient creatorClient = new DeltaClient(creator.channel, "recorder", REPOSITORY_ID);
    // Bind the client to the same participation as the recorder
    creatorClient.sendReconnectRequest(creator.participationId, 0);
    creatorClient.sendAddPartitionCommand(language);
    int eventsAfterCreation = creator.events.size();

    DeltaClient other = new DeltaClient(prepareChannel(server), "other", REPOSITORY_ID);
    other.sendSignOnRequest();
    Language otherCopy =
        (Language) server.retrieveAsClassifierInstance("MyRepo", "new-lang", serialization());
    other.monitorPartition(otherCopy);
    otherCopy.setName("Renamed");

    assertEquals(eventsAfterCreation + 1, creator.events.size());
    assertInstanceOf(PropertyChanged.class, creator.events.get(eventsAfterCreation));
  }

  /**
   * The repository subscribes a participation to the partitions it creates: {@link
   * DeltaClient#addPartition} relies on that, and does not send a superfluous subscription.
   */
  @Test
  public void addPartitionMonitorsThePartitionWithoutSubscribingToIt() {
    InMemoryServer server = createServerWithRepository();

    List<DeltaQuery> queries = new ArrayList<>();
    DeltaChannel creatorChannel =
        new InMemoryDeltaChannel() {
          @Override
          public DeltaQueryResponse sendQuery(
              @NotNull java.util.function.Function<String, DeltaQuery> queryProducer) {
            return super.sendQuery(
                queryId -> {
                  DeltaQuery query = queryProducer.apply(queryId);
                  queries.add(query);
                  return query;
                });
          }
        };
    server.monitorDeltaChannel(REPOSITORY_ID, creatorChannel);
    DeltaClient creator = new DeltaClient(creatorChannel, "creator", REPOSITORY_ID);
    creator.sendSignOnRequest();
    Language language = new Language("New Language", "new-lang", "new-lang-key");
    creator.addPartition(language);

    assertEquals(1, queries.size());
    assertInstanceOf(SignOnRequest.class, queries.get(0));

    // The changes of the creator are sent to the repository...
    language.setName("Renamed by creator");
    Language onServer =
        (Language) server.retrieveAsClassifierInstance("MyRepo", "new-lang", serialization());
    assertEquals("Renamed by creator", onServer.getName());

    // ...and the changes made by others are applied to the partition of the creator
    DeltaClient other = new DeltaClient(prepareChannel(server), "other", REPOSITORY_ID);
    other.sendSignOnRequest();
    other.monitorPartition(onServer);
    onServer.setName("Renamed by other");
    assertEquals("Renamed by other", language.getName());
  }

  /**
   * A client which monitors a partition with {@code subscribe} false before the sign-on still
   * subscribes to it upon sign-on, as a new participation is not subscribed to any partition.
   */
  @Test
  public void monitorPartitionWithoutSubscribingBeforeSignOnSubscribesUponSignOn() {
    InMemoryServer server = createServerWithRepository();
    DeltaClient creator = new DeltaClient(prepareChannel(server), "creator", REPOSITORY_ID);
    creator.sendSignOnRequest();
    creator.sendAddPartitionCommand(new Language("New Language", "new-lang", "new-lang-key"));

    Language copy =
        (Language) server.retrieveAsClassifierInstance("MyRepo", "new-lang", serialization());
    DeltaClient late = new DeltaClient(prepareChannel(server), "late", REPOSITORY_ID);
    late.monitorPartition(copy, false);
    late.sendSignOnRequest();

    copy.setName("Renamed by late");
    Language onServer =
        (Language) server.retrieveAsClassifierInstance("MyRepo", "new-lang", serialization());
    assertEquals("Renamed by late", onServer.getName());

    DeltaClient other = new DeltaClient(prepareChannel(server), "other", REPOSITORY_ID);
    other.sendSignOnRequest();
    other.monitorPartition(onServer);
    onServer.setName("Renamed by other");
    assertEquals("Renamed by other", copy.getName());
  }

  @Test
  public void reconnectReturnsTheLastSentSequenceNumber() {
    InMemoryServer server = createServerWithRepository();
    Language language = new Language("Language A", "lang-a", "lang-a-key");
    server.createPartition("MyRepo", language, serialization());

    DeltaClient client = new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID);
    client.sendSignOnRequest();
    client.monitorPartition(language);

    RecordingParticipant recorder = new RecordingParticipant(prepareChannel(server));
    recorder.signOn();
    recorder.channel.sendQuery(
        queryId -> new SubscribeToPartitionContentsRequest(queryId, "lang-a"));

    language.setName("Language B");
    language.setName("Language C");
    language.setName("Language D");
    assertEquals(3, recorder.events.size());
    int lastSequenceNumber =
        ((BaseDeltaEvent<?>) recorder.events.get(recorder.events.size() - 1)).sequenceNumber;
    assertTrue(lastSequenceNumber > 0);

    // Reconnect the same participation on a new channel
    DeltaChannel newChannel = prepareChannel(server);
    DeltaQueryResponse response =
        newChannel.sendQuery(
            queryId ->
                new ReconnectRequest(
                    queryId,
                    DeltaProtocolVersion.v2026_1,
                    "recorder",
                    REPOSITORY_ID,
                    recorder.participationId,
                    1));
    ReconnectResponse reconnectResponse = assertInstanceOf(ReconnectResponse.class, response);
    assertEquals(lastSequenceNumber, reconnectResponse.lastSentSequenceNumber);
  }

  @Test
  public void reconnectWithoutEventsReturnsZero() {
    InMemoryServer server = createServerWithRepository();
    RecordingParticipant recorder = new RecordingParticipant(prepareChannel(server));
    recorder.signOn();

    DeltaQueryResponse response =
        prepareChannel(server)
            .sendQuery(
                queryId ->
                    new ReconnectRequest(
                        queryId,
                        DeltaProtocolVersion.v2026_1,
                        "recorder",
                        REPOSITORY_ID,
                        recorder.participationId,
                        0));
    ReconnectResponse reconnectResponse = assertInstanceOf(ReconnectResponse.class, response);
    assertEquals(0, reconnectResponse.lastSentSequenceNumber);
  }

  @Test
  public void reconnectAfterSignOffIsRejected() {
    InMemoryServer server = createServerWithRepository();
    RecordingParticipant recorder = new RecordingParticipant(prepareChannel(server));
    recorder.signOn();
    recorder.channel.sendQuery(SignOffRequest::new);

    DeltaClient client = new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID);
    ErrorEventReceivedException e =
        assertThrows(
            ErrorEventReceivedException.class,
            () -> client.sendReconnectRequest(recorder.participationId, 0));
    assertEquals(StandardErrorCode.INVALID_PARTICIPATION.code, e.getCode());
    assertNull(client.getParticipationId());
  }
}
