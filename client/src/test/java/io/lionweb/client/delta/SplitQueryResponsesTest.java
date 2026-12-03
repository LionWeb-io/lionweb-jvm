package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.queries.ContinuedQueryResponse;
import io.lionweb.client.delta.messages.queries.ErrorResponse;
import io.lionweb.client.delta.messages.queries.ListAndSubscribePartitionsResponse;
import io.lionweb.client.delta.messages.queries.ListPartitionsResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.UnsubscribeFromPartitionContentsResponse;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Tests the reassembly of split query responses. */
public class SplitQueryResponsesTest {

  private static final MetaPointer CONCEPT = MetaPointer.get("l", "1", "c");

  private static SerializationChunk chunk(String... ids) {
    SerializationChunk chunk = new SerializationChunk();
    for (String id : ids) {
      chunk.addClassifierInstance(new SerializedClassifierInstance(id, CONCEPT));
    }
    return chunk;
  }

  private static List<String> ids(SerializationChunk chunk) {
    return chunk.getClassifierInstances().stream()
        .map(SerializedClassifierInstance::getID)
        .collect(Collectors.toList());
  }

  @Test
  public void responsesWhichAreNotSplitArePassedThrough() {
    SplitQueryResponses responses = new SplitQueryResponses();
    DeltaQueryResponse response = new UnsubscribeFromPartitionContentsResponse("q-1");
    assertSame(response, responses.receive(response));
    ListPartitionsResponse notSplit = new ListPartitionsResponse("q-2", chunk("p"));
    assertSame(notSplit, responses.receive(notSplit));
  }

  @Test
  public void splitResponsesAreReassembled() {
    SplitQueryResponses responses = new SplitQueryResponses();
    // Numbered from 0, as in the scenario of the specification
    assertNull(
        responses.receive(new SubscribeToPartitionContentsResponse("q-1", chunk("p", "a"), true)));
    assertNull(responses.receive(new ContinuedQueryResponse("q-1", chunk("b"), false, 0)));
    // Responses to other queries are not affected
    ListPartitionsResponse split = new ListPartitionsResponse("q-2", chunk("x"));
    split.split = true;
    assertNull(responses.receive(split));
    DeltaQueryResponse complete =
        responses.receive(new ContinuedQueryResponse("q-1", chunk("c", "d"), true, 1));
    SubscribeToPartitionContentsResponse contents =
        assertInstanceOf(SubscribeToPartitionContentsResponse.class, complete);
    assertFalse(contents.isSplit());
    assertEquals(List.of("p", "a", "b", "c", "d"), ids(contents.contents));

    ListPartitionsResponse partitions =
        assertInstanceOf(
            ListPartitionsResponse.class,
            responses.receive(new ContinuedQueryResponse("q-2", chunk("y"), true, 1)));
    assertFalse(partitions.isSplit());
    assertEquals(List.of("x", "y"), ids(partitions.partitions));

    assertNull(responses.receive(new ListAndSubscribePartitionsResponse("q-3", chunk("p"), true)));
    ListAndSubscribePartitionsResponse listed =
        assertInstanceOf(
            ListAndSubscribePartitionsResponse.class,
            responses.receive(new ContinuedQueryResponse("q-3", chunk("r"), true, 1)));
    assertEquals(List.of("p", "r"), ids(listed.partitions));
  }

  @Test
  public void invalidContinuedResponsesBecomeErrors() {
    SplitQueryResponses responses = new SplitQueryResponses();
    ErrorResponse error =
        assertInstanceOf(
            ErrorResponse.class,
            responses.receive(new ContinuedQueryResponse("q-1", chunk("b"), true, 1)));
    assertEquals(StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE.code, error.errorCode);
    assertEquals("q-1", error.queryId);

    assertNull(
        responses.receive(new SubscribeToPartitionContentsResponse("q-2", chunk("p"), true)));
    assertNull(responses.receive(new ContinuedQueryResponse("q-2", chunk("a"), false, 1)));
    error =
        assertInstanceOf(
            ErrorResponse.class,
            responses.receive(new ContinuedQueryResponse("q-2", chunk("a"), false, 1)));
    assertEquals(StandardErrorCode.DUPLICATE_CONTINUED_CHUNK.code, error.errorCode);
    // The response has been discarded
    error =
        assertInstanceOf(
            ErrorResponse.class,
            responses.receive(new ContinuedQueryResponse("q-2", chunk("b"), true, 2)));
    assertEquals(StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE.code, error.errorCode);
  }
}
