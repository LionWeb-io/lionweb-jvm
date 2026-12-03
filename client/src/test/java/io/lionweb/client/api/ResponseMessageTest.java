package io.lionweb.client.api;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Reading the messages of responses, named messages (2024.1) or additionalInfos (2026.1). */
public class ResponseMessageTest {

  private static JsonObject parse(String json) {
    return JsonParser.parseString(json).getAsJsonObject();
  }

  @Test
  public void messagesOnly() {
    JsonObject response =
        parse(
            "{\"success\":true,\"messages\":[{\"kind\":\"IdNotFound\",\"message\":\"x\","
                + "\"data\":{\"nodeId\":\"n1\"}}]}");
    assertEquals(
        List.of(new ResponseMessage("IdNotFound", "x", Map.of("nodeId", "n1"))),
        ResponseMessage.fromResponse(response));
    assertNotNull(ResponseMessage.messagesArray(response));
  }

  @Test
  public void additionalInfosOnly() {
    JsonObject response =
        parse(
            "{\"success\":true,\"additionalInfos\":[{\"kind\":\"IdNotFound\",\"message\":\"x\","
                + "\"data\":{\"nodeId\":\"n1\"}},{\"kind\":\"Info\",\"distribute\":true,"
                + "\"message\":\"y\",\"data\":{}}]}");
    List<ResponseMessage> messages = ResponseMessage.fromResponse(response);
    assertEquals(
        List.of(
            new ResponseMessage("IdNotFound", "x", Map.of("nodeId", "n1")),
            new ResponseMessage("Info", "y", null, true)),
        messages);
    assertFalse(messages.get(0).isDistribute());
    assertTrue(messages.get(1).isDistribute());
  }

  @Test
  public void additionalInfosArePreferredToMessages() {
    JsonObject response =
        parse(
            "{\"success\":true,\"messages\":[{\"kind\":\"Old\",\"message\":\"\"}],"
                + "\"additionalInfos\":[{\"kind\":\"New\",\"message\":\"\"}]}");
    assertEquals(List.of(new ResponseMessage("New", "")), ResponseMessage.fromResponse(response));
  }

  @Test
  public void neither() {
    JsonObject response = parse("{\"success\":true}");
    assertEquals(List.of(), ResponseMessage.fromResponse(response));
    assertNull(ResponseMessage.messagesArray(response));
    assertEquals(List.of(), ResponseMessage.fromResponseBody("{\"success\":false}"));
    // Not arrays: ignored
    assertEquals(
        List.of(),
        ResponseMessage.fromResponse(parse("{\"messages\":{},\"additionalInfos\":\"x\"}")));
  }

  @Test
  public void nonArrayAdditionalInfosFallBackToMessages() {
    JsonObject response =
        parse("{\"additionalInfos\":null,\"messages\":[{\"kind\":\"K\",\"message\":\"m\"}]}");
    assertEquals(List.of(new ResponseMessage("K", "m")), ResponseMessage.fromResponse(response));
  }

  @Test
  public void toJsonRoundTrip() {
    ResponseMessage plain = new ResponseMessage("K", "m", Map.of("a", "1"));
    ResponseMessage distributed = new ResponseMessage("K", "m", Map.of("a", "1"), true);
    assertFalse(plain.toJson().has("distribute"));
    assertTrue(distributed.toJson().get("distribute").getAsBoolean());
    assertEquals(
        "{\"kind\":\"K\",\"message\":\"m\",\"data\":{\"a\":\"1\"}}", plain.toJson().toString());

    JsonObject response = new JsonObject();
    com.google.gson.JsonArray array = new com.google.gson.JsonArray();
    array.add(plain.toJson());
    array.add(distributed.toJson());
    response.add("additionalInfos", array);
    assertEquals(List.of(plain, distributed), ResponseMessage.fromResponse(response));
    assertNotEquals(plain, distributed);
  }
}
