package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.client.delta.messages.commands.CustomCommand;
import io.lionweb.client.delta.messages.events.CustomEvent;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.queries.CustomQuery;
import io.lionweb.client.delta.messages.queries.CustomQueryResponse;
import io.lionweb.client.delta.messages.queries.ErrorResponse;
import io.lionweb.client.delta.messages.queries.ListPartitionsRequest;
import io.lionweb.client.delta.messages.queries.ListPartitionsResponse;
import io.lionweb.client.delta.messages.queries.participations.SignOnRequest;
import io.lionweb.client.delta.messages.queries.participations.SignOnResponse;
import io.lionweb.client.inmemory.InMemoryServer;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

/**
 * Verifies how custom messages are handled: the in-memory repository answers the custom queries and
 * commands, which it does not understand, with a {@code messageKindUnknown} error, and keeps
 * working afterward; the client ignores the custom events, but takes their sequence numbers into
 * account.
 */
public class DeltaCustomMessagesTest extends AbstractDeltaProtocolTest {

  private static JsonObject content() {
    JsonObject content = new JsonObject();
    content.addProperty("myMember", "my value");
    return content;
  }

  @Test
  public void customQueryIsAnsweredWithMessageKindUnknown() {
    InMemoryServer server = createServerWithRepository();
    DeltaChannel channel = prepareChannel(server);

    DeltaQueryResponse response =
        channel.sendQuery(queryId -> new CustomQuery(queryId, "Custom_myQuery", content()));
    ErrorResponse error = assertInstanceOf(ErrorResponse.class, response);
    assertEquals(StandardErrorCode.MESSAGE_KIND_UNKNOWN.code, error.errorCode);
    assertTrue(error.message.contains("Custom_myQuery"));

    // The server keeps working after the unknown query
    assertInstanceOf(ListPartitionsResponse.class, channel.sendQuery(ListPartitionsRequest::new));
  }

  @Test
  public void customCommandIsAnsweredWithMessageKindUnknown() {
    InMemoryServer server = createServerWithRepository();
    DeltaChannel channel = prepareChannel(server);

    DeltaQueryResponse signOn =
        channel.sendQuery(
            queryId ->
                new SignOnRequest(
                    queryId, DeltaProtocolVersion.v2026_1, "my-client-1", REPOSITORY_ID));
    String participationId = ((SignOnResponse) signOn).participationId;

    List<DeltaEvent> events = new ArrayList<>();
    channel.registerEventReceiver(
        new DeltaEventReceiver() {
          @Override
          public void receiveEvent(@NotNull DeltaEvent event) {
            events.add(event);
          }

          @Override
          public @NotNull String getParticipationId() {
            return participationId;
          }
        });

    channel.sendCommand(
        participationId, commandId -> new CustomCommand(commandId, "Custom_myCommand", content()));

    assertEquals(1, events.size());
    ErrorEvent errorEvent = assertInstanceOf(ErrorEvent.class, events.get(0));
    assertEquals(StandardErrorCode.MESSAGE_KIND_UNKNOWN.code, errorEvent.errorCode);
    assertTrue(errorEvent.message.contains("Custom_myCommand"));
    assertEquals(1, errorEvent.originCommands.size());
    assertEquals(participationId, errorEvent.originCommands.get(0).participationId);

    // The server keeps working after the unknown command
    assertInstanceOf(ListPartitionsResponse.class, channel.sendQuery(ListPartitionsRequest::new));
  }

  @Test
  public void deltaClientSendsCustomMessages() {
    InMemoryServer server = createServerWithRepository();
    List<ErrorEvent> errors = new ArrayList<>();
    DeltaClient client =
        new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID) {
          @Override
          protected void onErrorEvent(@NotNull ErrorEvent event) {
            errors.add(event);
          }
        };
    client.sendSignOnRequest();

    ErrorEventReceivedException e =
        assertThrows(
            ErrorEventReceivedException.class,
            () -> client.sendCustomQuery("Custom_myQuery", content()));
    assertEquals(StandardErrorCode.MESSAGE_KIND_UNKNOWN.code, e.getCode());

    client.sendCustomCommand("Custom_myCommand", content());
    assertEquals(1, errors.size());
    assertEquals(StandardErrorCode.MESSAGE_KIND_UNKNOWN.code, errors.get(0).errorCode);

    assertThrows(
        IllegalArgumentException.class, () -> client.sendCustomCommand("myCommand", content()));
    assertThrows(
        IllegalArgumentException.class, () -> client.sendCustomQuery("Custom_", content()));
  }

  @Test
  public void deltaClientIgnoresCustomEventsButCountsThem() {
    InMemoryServer server = createServerWithRepository();
    List<CustomEvent> customEvents = new ArrayList<>();
    DeltaClient client =
        new DeltaClient(prepareChannel(server), "my-client", REPOSITORY_ID) {
          @Override
          protected void onCustomEvent(@NotNull CustomEvent event) {
            customEvents.add(event);
          }
        };
    client.sendSignOnRequest();

    client.receiveEvent(new CustomEvent(1, "Custom_myEvent", content()));
    assertEquals(1, client.getLastSequenceNumber());
    assertEquals(1, customEvents.size());
    assertEquals("Custom_myEvent", customEvents.get(0).getMessageKind());

    // The default implementation ignores them
    DeltaClient plain = new DeltaClient(prepareChannel(server), "plain", REPOSITORY_ID);
    plain.sendSignOnRequest();
    plain.receiveEvent(new CustomEvent(1, "Custom_myEvent", content()));
    assertEquals(1, plain.getLastSequenceNumber());
  }

  @Test
  public void customMessagesAreSerializedWithTheirContent() {
    DeltaMessageSerialization serialization = new DeltaMessageSerialization();

    CustomQuery query = new CustomQuery("q-1", "Custom_myQuery", content());
    String json = serialization.serialize(query);
    CustomQuery readQuery = assertInstanceOf(CustomQuery.class, serialization.deserialize(json));
    assertEquals("Custom_myQuery", readQuery.getMessageKind());
    assertEquals("q-1", readQuery.queryId);
    assertEquals(content(), readQuery.getContent());
    CustomQueryResponse response = readQuery.toResponse();
    assertEquals("q-1", response.queryId);
    assertEquals(content(), response.getContent());

    CustomCommand command = new CustomCommand("cmd-1", "Custom_myCommand", content());
    CustomCommand readCommand =
        assertInstanceOf(
            CustomCommand.class, serialization.deserialize(serialization.serialize(command)));
    assertEquals("cmd-1", readCommand.commandId);
    assertEquals(content(), readCommand.getContent());

    CustomEvent event = new CustomEvent(3, "Custom_myEvent", content());
    event.addSource(new CommandSource("participation-1", "cmd-1"));
    CustomEvent readEvent =
        assertInstanceOf(
            CustomEvent.class, serialization.deserialize(serialization.serialize(event)));
    assertEquals(3, readEvent.sequenceNumber);
    assertEquals(event.originCommands, readEvent.originCommands);
    assertEquals(content(), readEvent.getContent());
    assertInstanceOf(BaseDeltaEvent.class, readEvent);

    // Unknown kinds which are not custom are still read as null
    assertNull(
        serialization.deserialize(
            "{\"messageKind\":\"Unknown\",\"queryId\":\"q-1\",\"additionalInfos\":[]}"));
  }
}
