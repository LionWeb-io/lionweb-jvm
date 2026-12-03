package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.lionweb.client.delta.messages.AdditionalInfo;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.commands.ChangeClassifier;
import io.lionweb.client.delta.messages.commands.CompositeCommand;
import io.lionweb.client.delta.messages.commands.ContinuedCommand;
import io.lionweb.client.delta.messages.commands.CustomCommand;
import io.lionweb.client.delta.messages.commands.annotations.*;
import io.lionweb.client.delta.messages.commands.children.*;
import io.lionweb.client.delta.messages.commands.partitions.AddPartition;
import io.lionweb.client.delta.messages.commands.partitions.DeletePartition;
import io.lionweb.client.delta.messages.commands.properties.AddProperty;
import io.lionweb.client.delta.messages.commands.properties.ChangeProperty;
import io.lionweb.client.delta.messages.commands.properties.DeleteProperty;
import io.lionweb.client.delta.messages.commands.references.AddReference;
import io.lionweb.client.delta.messages.commands.references.ChangeReference;
import io.lionweb.client.delta.messages.commands.references.DeleteReference;
import io.lionweb.client.delta.messages.events.ClassifierChanged;
import io.lionweb.client.delta.messages.events.CompositeEvent;
import io.lionweb.client.delta.messages.events.ContinuedEvent;
import io.lionweb.client.delta.messages.events.CustomEvent;
import io.lionweb.client.delta.messages.events.ErrorEvent;
import io.lionweb.client.delta.messages.events.NoOp;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.annotations.*;
import io.lionweb.client.delta.messages.events.children.*;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.events.partitions.PartitionDeleted;
import io.lionweb.client.delta.messages.events.properties.PropertyAdded;
import io.lionweb.client.delta.messages.events.properties.PropertyChanged;
import io.lionweb.client.delta.messages.events.properties.PropertyDeleted;
import io.lionweb.client.delta.messages.events.references.ReferenceAdded;
import io.lionweb.client.delta.messages.events.references.ReferenceChanged;
import io.lionweb.client.delta.messages.events.references.ReferenceDeleted;
import io.lionweb.client.delta.messages.queries.*;
import io.lionweb.client.delta.messages.queries.participations.*;
import io.lionweb.client.delta.messages.queries.subscriptions.*;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedReferenceValue;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Validates the JSON produced by {@link DeltaMessageSerialization} against the LionWeb Delta
 * protocol 2026.1 JSON schema (Appendix A of the specification, vendored as a test resource).
 *
 * <p>One instance of every registered message class is serialized and validated. The test also
 * fails if a message kind of the schema has no Java class. Custom messages, whose kind is not a
 * constant, are validated separately.
 */
public class DeltaMessageSchemaTest {

  private static final String SCHEMA_RESOURCE = "/delta/2026.1/delta.schema.json";

  private static final DeltaMessageSerialization SERIALIZATION = new DeltaMessageSerialization();

  private static final MetaPointer CONCEPT = MetaPointer.get("my-language", "1", "my-concept");
  private static final MetaPointer OTHER_CONCEPT =
      MetaPointer.get("my-language", "1", "my-other-concept");
  private static final MetaPointer PROPERTY = MetaPointer.get("my-language", "1", "my-property");
  private static final MetaPointer CONTAINMENT =
      MetaPointer.get("my-language", "1", "my-containment");
  private static final MetaPointer OTHER_CONTAINMENT =
      MetaPointer.get("my-language", "1", "my-other-containment");
  private static final MetaPointer REFERENCE = MetaPointer.get("my-language", "1", "my-reference");

  private static JsonObject schemaJson;
  private static Schema rootSchema;

  @BeforeAll
  static void loadSchema() {
    try (InputStream is = DeltaMessageSchemaTest.class.getResourceAsStream(SCHEMA_RESOURCE)) {
      assertNotNull(is, "Schema resource not found: " + SCHEMA_RESOURCE);
      try (Reader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
        schemaJson = JsonParser.parseReader(reader).getAsJsonObject();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    rootSchema = compile(schemaJson);
  }

  private static Schema compile(JsonObject schema) {
    SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    return registry.getSchema(schema.toString(), InputFormat.JSON);
  }

  /** A schema that validates only messages of the given kind, for precise error messages. */
  private static Schema schemaForKind(String kind) {
    JsonObject schema = schemaJson.deepCopy();
    schema.remove("anyOf");
    schema.remove("$id");
    schema.addProperty("$ref", "#/$defs/" + kind);
    return compile(schema);
  }

  /**
   * The message kinds of the schema, i.e. the definitions whose {@code messageKind} is a constant.
   * Custom messages have a pattern instead of a constant and are therefore not included.
   */
  private static Set<String> schemaMessageKinds() {
    JsonObject defs = schemaJson.getAsJsonObject("$defs");
    Set<String> kinds = new TreeSet<>();
    for (Map.Entry<String, JsonElement> def : defs.entrySet()) {
      JsonObject properties = def.getValue().getAsJsonObject().getAsJsonObject("properties");
      if (properties == null || !properties.has("messageKind")) continue;
      JsonObject messageKind = properties.getAsJsonObject("messageKind");
      if (messageKind.has("const")) {
        kinds.add(messageKind.get("const").getAsString());
      }
    }
    return kinds;
  }

  @Test
  void everySchemaMessageKindHasAClass() {
    Set<String> missing =
        schemaMessageKinds().stream()
            .filter(kind -> !SERIALIZATION.isKnownKind(kind))
            .collect(Collectors.toCollection(TreeSet::new));
    assertTrue(missing.isEmpty(), "Message kinds of the schema without a Java class: " + missing);
  }

  @Test
  void everyRegisteredClassIsASchemaMessageKind() {
    Set<String> unknown = new TreeSet<>(DeltaMessageSerialization.getKnownKinds());
    unknown.removeAll(schemaMessageKinds());
    assertTrue(unknown.isEmpty(), "Registered message kinds not in the schema: " + unknown);
  }

  @Test
  void everyRegisteredClassHasASample() {
    Set<String> missing = new TreeSet<>(DeltaMessageSerialization.getKnownKinds());
    missing.removeAll(samples().keySet());
    assertTrue(missing.isEmpty(), "Registered message kinds without a sample: " + missing);
  }

  static Stream<String> registeredKinds() {
    return DeltaMessageSerialization.getKnownKinds().stream().sorted();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("registeredKinds")
  void serializedMessageValidatesAgainstSchema(String kind) {
    Supplier<Object> sample = samples().get(kind);
    assertNotNull(sample, "No sample for " + kind);
    Object message = sample.get();
    assertSame(SERIALIZATION.getClassForKind(kind), message.getClass());

    String json = SERIALIZATION.serialize(message);
    assertValid(kind, json);

    // The serialized message can be read back and serialized again to the same JSON
    Object readBack = SERIALIZATION.deserialize(json);
    assertNotNull(readBack, "Unable to read back " + json);
    assertSame(message.getClass(), readBack.getClass());
    assertEquals(
        JsonParser.parseString(json), JsonParser.parseString(SERIALIZATION.serialize(readBack)));
  }

  @Test
  void splitIsOnlyWrittenWhenTrue() {
    AddPartition notSplit = new AddPartition("cmd-1", chunk("partition-1", null));
    assertFalse(
        JsonParser.parseString(SERIALIZATION.serialize(notSplit)).getAsJsonObject().has("split"));

    AddPartition split = new AddPartition("cmd-1", chunk("partition-1", null), true);
    String json = SERIALIZATION.serialize(split);
    assertTrue(JsonParser.parseString(json).getAsJsonObject().get("split").getAsBoolean());
    assertValid("AddPartition", json);
  }

  @Test
  void absentOptionalReferenceMembersAreNotWrittenAsNull() {
    AddReference command = new AddReference("cmd-1", "node-1", REFERENCE, 0, null, "target");
    String json = SERIALIZATION.serialize(command);
    JsonObject object = JsonParser.parseString(json).getAsJsonObject();
    assertFalse(object.has("newReference"));
    assertEquals("target", object.get("newResolveInfo").getAsString());
    assertValid("AddReference", json);
  }

  @Test
  void schemaRejectsNullOptionalMembers() {
    // Guards against a validator that accepts everything
    String json =
        "{\"messageKind\":\"AddReference\",\"parent\":\"node-1\",\"reference\":"
            + "{\"language\":\"l\",\"version\":\"1\",\"key\":\"r\"},\"index\":0,"
            + "\"newReference\":null,\"commandId\":\"cmd-1\",\"additionalInfos\":[]}";
    assertFalse(schemaForKind("AddReference").validate(json, InputFormat.JSON).isEmpty());
    assertFalse(rootSchema.validate(json, InputFormat.JSON).isEmpty());
  }

  @Test
  void unknownProtocolVersionIsReadAsNull() {
    String json =
        "{\"messageKind\":\"SignOnRequest\",\"deltaProtocolVersion\":\"1999.1\","
            + "\"clientId\":\"client-1\",\"repositoryId\":\"repo\",\"queryId\":\"q-1\","
            + "\"additionalInfos\":[]}";
    SignOnRequest request = (SignOnRequest) SERIALIZATION.deserialize(json);
    assertNotNull(request);
    assertNull(request.deltaProtocolVersion);
    assertEquals("repo", request.repositoryId);
  }

  private static void assertValid(String kind, String json) {
    List<Error> errors = schemaForKind(kind).validate(json, InputFormat.JSON);
    if (!errors.isEmpty()) {
      fail(
          kind
              + " does not validate against the delta schema:\n"
              + errors.stream()
                  .map(e -> "  - " + e.getInstanceLocation() + ": " + e.getMessage())
                  .collect(Collectors.joining("\n"))
              + "\nJSON: "
              + json);
    }
    assertTrue(
        rootSchema.validate(json, InputFormat.JSON).isEmpty(),
        kind + " does not validate against the root delta schema: " + json);
  }

  // ===================================================================
  // Samples
  // ===================================================================

  /**
   * A node with a property without value, a reference target without resolveInfo and without
   * parent: the nulls the schema allows inside nodes.
   */
  private static SerializationChunk chunk(String id, String parent) {
    SerializedClassifierInstance node = new SerializedClassifierInstance(id, CONCEPT);
    node.setParentNodeID(parent);
    node.setPropertyValue(PROPERTY, null);
    node.addChild(CONTAINMENT, "child-1");
    node.addReferenceValue(REFERENCE, new SerializedReferenceValue.Entry("target-1", null));
    node.addReferenceValue(REFERENCE, new SerializedReferenceValue.Entry(null, "by-name"));
    node.addAnnotation("annotation-1");
    SerializationChunk chunk = new SerializationChunk();
    chunk.addClassifierInstance(node);
    return chunk;
  }

  private static <C extends DeltaCommand> C withInfo(C command) {
    command.additionalInfos.add(info());
    return command;
  }

  private static <E extends BaseDeltaEvent<?>> E withSource(E event) {
    event.addSource(new CommandSource("participation-1", "cmd-1"));
    event.additionalInfos.add(info());
    return event;
  }

  private static AdditionalInfo info() {
    JsonObject data = new JsonObject();
    data.addProperty("key-1", "value");
    return new AdditionalInfo("my-info", true, "some information", data);
  }

  private static final List<String> DESCENDANTS = Arrays.asList("descendant-1", "descendant-2");
  private static final String[] DESCENDANTS_ARRAY = DESCENDANTS.toArray(new String[0]);

  private static Map<String, Supplier<Object>> samples() {
    Map<String, Supplier<Object>> s = new LinkedHashMap<>();
    // Commands
    s.put("AddPartition", () -> withInfo(new AddPartition("cmd-1", chunk("partition-1", null))));
    s.put("DeletePartition", () -> withInfo(new DeletePartition("cmd-1", "partition-1")));
    s.put(
        "ChangeClassifier", () -> withInfo(new ChangeClassifier("cmd-1", "node-1", OTHER_CONCEPT)));
    s.put(
        "CompositeCommand",
        () ->
            withInfo(
                new CompositeCommand(
                    "cmd-1",
                    new ArrayList<>(
                        Arrays.asList(
                            new DeleteProperty("cmd-2", "node-1", PROPERTY),
                            new AddChild(
                                "cmd-3", "node-1", chunk("node-2", "node-1"), CONTAINMENT, 0))))));
    s.put(
        "AddChild",
        () -> withInfo(new AddChild("cmd-1", "node-1", chunk("node-2", "node-1"), CONTAINMENT, 0)));
    s.put(
        "DeleteChild",
        () -> withInfo(new DeleteChild("cmd-1", "node-1", CONTAINMENT, 0, "node-2")));
    s.put(
        "ReplaceChild",
        () ->
            withInfo(
                new ReplaceChild(
                    "cmd-1", chunk("node-3", "node-1"), "node-1", CONTAINMENT, 0, "node-2")));
    s.put(
        "MoveChildFromContainmentInOtherParent",
        () ->
            withInfo(
                new MoveChildFromContainmentInOtherParent(
                    "cmd-1", "node-1", CONTAINMENT, 0, "node-2", OTHER_CONTAINMENT, 1, "node-3")));
    s.put(
        "MoveChildFromOtherContainmentInSameParent",
        () ->
            withInfo(
                new MoveChildFromOtherContainmentInSameParent(
                    "cmd-1", CONTAINMENT, 0, "node-3", "node-1", OTHER_CONTAINMENT, 1)));
    s.put(
        "MoveChildInSameContainmentInSameParent",
        () ->
            withInfo(
                new MoveChildInSameContainmentInSameParent(
                    "cmd-1", -1, "node-3", "node-1", CONTAINMENT, 1)));
    s.put(
        "MoveAndReplaceChildFromContainmentInOtherParent",
        () ->
            withInfo(
                new MoveAndReplaceChildFromContainmentInOtherParent(
                    "cmd-1",
                    "node-1",
                    CONTAINMENT,
                    0,
                    "node-2",
                    OTHER_CONTAINMENT,
                    1,
                    "node-4",
                    "node-3")));
    s.put(
        "MoveAndReplaceChildFromOtherContainmentInSameParent",
        () ->
            withInfo(
                new MoveAndReplaceChildFromOtherContainmentInSameParent(
                    "cmd-1", CONTAINMENT, 0, "node-4", "node-3", "node-1", OTHER_CONTAINMENT, 1)));
    s.put(
        "MoveAndReplaceChildInSameContainmentInSameParent",
        () ->
            withInfo(
                new MoveAndReplaceChildInSameContainmentInSameParent(
                    "cmd-1", "node-1", CONTAINMENT, 1, 0, "node-4", "node-3")));
    s.put("AddProperty", () -> withInfo(new AddProperty("cmd-1", "node-1", PROPERTY, "a value")));
    s.put(
        "ChangeProperty",
        () -> withInfo(new ChangeProperty("cmd-1", "node-1", PROPERTY, "a value")));
    s.put("DeleteProperty", () -> withInfo(new DeleteProperty("cmd-1", "node-1", PROPERTY)));
    s.put(
        "AddReference",
        () -> withInfo(new AddReference("cmd-1", "node-1", REFERENCE, 0, "node-2", "node 2")));
    s.put(
        "ChangeReference",
        () ->
            withInfo(
                new ChangeReference(
                    "cmd-1", "node-1", REFERENCE, 0, "node-2", null, null, "node 3")));
    s.put(
        "DeleteReference",
        () -> withInfo(new DeleteReference("cmd-1", "node-1", REFERENCE, 0, "node-2", null)));
    s.put(
        "AddAnnotation",
        () -> withInfo(new AddAnnotation("cmd-1", "node-1", chunk("ann-1", "node-1"), 0)));
    s.put("DeleteAnnotation", () -> withInfo(new DeleteAnnotation("cmd-1", "node-1", 0, "ann-1")));
    s.put(
        "ReplaceAnnotation",
        () ->
            withInfo(
                new ReplaceAnnotation("cmd-1", chunk("ann-2", "node-1"), "node-1", 0, "ann-1")));
    s.put(
        "MoveAnnotationInSameParent",
        () -> withInfo(new MoveAnnotationInSameParent("cmd-1", 1, "ann-1", "node-1", 0)));
    s.put(
        "MoveAnnotationFromOtherParent",
        () ->
            withInfo(
                new MoveAnnotationFromOtherParent("cmd-1", "node-1", 0, "ann-1", "node-2", 1)));
    s.put(
        "MoveAndReplaceAnnotationInSameParent",
        () ->
            withInfo(
                new MoveAndReplaceAnnotationInSameParent(
                    "cmd-1", 1, "ann-2", "ann-1", "node-1", 0)));
    s.put(
        "MoveAndReplaceAnnotationFromOtherParent",
        () ->
            withInfo(
                new MoveAndReplaceAnnotationFromOtherParent(
                    "cmd-1", "node-1", 0, "ann-2", "ann-1", "node-2", 1)));

    // Events
    s.put(
        "PartitionAdded",
        () -> {
          PartitionAdded event = new PartitionAdded(1, chunk("partition-1", null));
          event.setSplit(true);
          return withSource(event);
        });
    s.put(
        "PartitionDeleted", () -> withSource(new PartitionDeleted(1, "partition-1", DESCENDANTS)));
    s.put(
        "ClassifierChanged",
        () -> withSource(new ClassifierChanged(1, "node-1", OTHER_CONCEPT, CONCEPT)));
    s.put(
        "CompositeEvent",
        () ->
            withSource(
                new CompositeEvent(
                    1,
                    new ArrayList<>(
                        Arrays.asList(
                            withSource(new PropertyDeleted(2, "node-1", PROPERTY, "old")),
                            withSource(new NoOp(3)))))));
    s.put(
        "ErrorEvent",
        () -> withSource(new ErrorEvent(1, StandardErrorCode.UNKNOWN_NODE, "Unknown node")));
    s.put("NoOpEvent", () -> withSource(new NoOp(1)));
    s.put(
        "ChildAdded",
        () -> withSource(new ChildAdded(1, "node-1", chunk("node-2", "node-1"), CONTAINMENT, 0)));
    s.put(
        "ChildDeleted",
        () -> withSource(new ChildDeleted(1, "node-1", "node-2", DESCENDANTS, 0, CONTAINMENT)));
    s.put(
        "ChildReplaced",
        () ->
            withSource(
                new ChildReplaced(
                    1,
                    "node-1",
                    chunk("node-3", "node-1"),
                    "node-2",
                    DESCENDANTS,
                    CONTAINMENT,
                    0)));
    s.put(
        "ChildMovedFromContainmentInOtherParent",
        () -> {
          ChildMovedFromContainmentInOtherParent event =
              new ChildMovedFromContainmentInOtherParent(1, "node-1", CONTAINMENT, 0, "node-3");
          event.oldParent = "node-2";
          event.oldContainment = OTHER_CONTAINMENT;
          event.oldIndex = 1;
          return withSource(event);
        });
    s.put(
        "ChildMovedFromOtherContainmentInSameParent",
        () -> {
          ChildMovedFromOtherContainmentInSameParent event =
              new ChildMovedFromOtherContainmentInSameParent(1, CONTAINMENT, 0, "node-3");
          event.parent = "node-1";
          event.oldContainment = OTHER_CONTAINMENT;
          event.oldIndex = 1;
          return withSource(event);
        });
    s.put(
        "ChildMovedInSameContainmentInSameParent",
        () ->
            withSource(
                new ChildMovedInSameContainmentInSameParent(
                    1, -1, "node-3", "node-1", CONTAINMENT, 1)));
    s.put(
        "ChildMovedAndReplacedFromContainmentInOtherParent",
        () ->
            withSource(
                new ChildMovedAndReplacedFromContainmentInOtherParent(
                    1,
                    "node-1",
                    CONTAINMENT,
                    0,
                    "node-3",
                    "node-2",
                    OTHER_CONTAINMENT,
                    1,
                    "node-4",
                    DESCENDANTS)));
    s.put(
        "ChildMovedAndReplacedFromOtherContainmentInSameParent",
        () ->
            withSource(
                new ChildMovedAndReplacedFromOtherContainmentInSameParent(
                    1,
                    CONTAINMENT,
                    0,
                    "node-3",
                    "node-1",
                    OTHER_CONTAINMENT,
                    1,
                    "node-4",
                    DESCENDANTS)));
    s.put(
        "ChildMovedAndReplacedInSameContainmentInSameParent",
        () ->
            withSource(
                new ChildMovedAndReplacedInSameContainmentInSameParent(
                    1, 1, "node-3", "node-1", CONTAINMENT, 0, "node-4", DESCENDANTS)));
    s.put("PropertyAdded", () -> withSource(new PropertyAdded(1, "node-1", PROPERTY, "a value")));
    s.put(
        "PropertyChanged",
        () -> withSource(new PropertyChanged(1, "node-1", PROPERTY, "new value", "old value")));
    s.put(
        "PropertyDeleted",
        () -> withSource(new PropertyDeleted(1, "node-1", PROPERTY, "old value")));
    s.put(
        "ReferenceAdded",
        () -> withSource(new ReferenceAdded(1, "node-1", REFERENCE, 0, "node-2", null)));
    s.put(
        "ReferenceChanged",
        () ->
            withSource(
                new ReferenceChanged(1, "node-1", REFERENCE, 0, null, "node 3", "node-2", null)));
    s.put(
        "ReferenceDeleted",
        () -> withSource(new ReferenceDeleted(1, "node-1", REFERENCE, 0, "node-2", "node 2")));
    s.put(
        "AnnotationAdded",
        () -> withSource(new AnnotationAdded(1, "node-1", chunk("ann-1", "node-1"), 0)));
    s.put(
        "AnnotationDeleted",
        () -> withSource(new AnnotationDeleted(1, "ann-1", DESCENDANTS_ARRAY, "node-1", 0)));
    s.put(
        "AnnotationReplaced",
        () ->
            withSource(
                new AnnotationReplaced(
                    1, chunk("ann-2", "node-1"), "ann-1", DESCENDANTS_ARRAY, "node-1", 0)));
    s.put(
        "AnnotationMovedInSameParent",
        () -> withSource(new AnnotationMovedInSameParent(1, 1, "ann-1", "node-1", 0)));
    s.put(
        "AnnotationMovedFromOtherParent",
        () -> withSource(new AnnotationMovedFromOtherParent(1, "node-1", 0, "ann-1", "node-2", 1)));
    s.put(
        "AnnotationMovedAndReplacedInSameParent",
        () ->
            withSource(
                new AnnotationMovedAndReplacedInSameParent(
                    1, 1, "ann-1", "node-1", 0, "ann-2", DESCENDANTS_ARRAY)));
    s.put(
        "AnnotationMovedAndReplacedFromOtherParent",
        () ->
            withSource(
                new AnnotationMovedAndReplacedFromOtherParent(
                    1, "node-1", 0, "ann-1", "node-2", 1, "ann-2", DESCENDANTS_ARRAY)));

    // Queries and responses
    s.put(
        "SignOnRequest",
        () -> new SignOnRequest("q-1", DeltaProtocolVersion.v2026_1, "client-1", "repo"));
    s.put("SignOnResponse", () -> new SignOnResponse("q-1", "participation-1"));
    s.put("SignOffRequest", () -> new SignOffRequest("q-1"));
    s.put("SignOffResponse", () -> new SignOffResponse("q-1"));
    s.put(
        "ReconnectRequest",
        () ->
            new ReconnectRequest(
                "q-1", DeltaProtocolVersion.v2026_1, "client-1", "repo", "participation-1", 3));
    s.put("ReconnectResponse", () -> new ReconnectResponse("q-1", 5));
    s.put("ListPartitionsRequest", () -> new ListPartitionsRequest("q-1", 0));
    s.put(
        "ListPartitionsResponse",
        () -> new ListPartitionsResponse("q-1", chunk("partition-1", null)));
    s.put("ListAndSubscribePartitionsRequest", () -> new ListAndSubscribePartitionsRequest("q-1"));
    s.put(
        "ListAndSubscribePartitionsResponse",
        () -> new ListAndSubscribePartitionsResponse("q-1", chunk("partition-1", null), true));
    s.put("GetAvailableIdsRequest", () -> new GetAvailableIdsRequest("q-1", 2));
    s.put(
        "GetAvailableIdsResponse",
        () -> new GetAvailableIdsResponse("q-1", new String[] {"id-1", "id-2"}));
    s.put(
        "ErrorResponse",
        () -> new ErrorResponse("q-1", StandardErrorCode.UNKNOWN_NODE, "Unknown node"));
    s.put(
        "InformAboutChangingPartitionsRequest",
        () -> {
          InformAboutChangingPartitionsRequest request =
              new InformAboutChangingPartitionsRequest("q-1");
          request.creation = true;
          request.depthLimit = 1;
          return request;
        });
    s.put(
        "InformAboutChangingPartitionsResponse",
        () -> new InformAboutChangingPartitionsResponse("q-1"));
    s.put(
        "SubscribeToPartitionContentsRequest",
        () -> new SubscribeToPartitionContentsRequest("q-1", "partition-1"));
    s.put(
        "SubscribeToPartitionContentsResponse",
        () -> new SubscribeToPartitionContentsResponse("q-1", chunk("partition-1", null)));
    s.put(
        "SubscribeToChangingPartitionsRequest",
        () -> new SubscribeToChangingPartitionsRequest("q-1", true, false));
    s.put(
        "SubscribeToChangingPartitionsResponse",
        () -> new SubscribeToChangingPartitionsResponse("q-1"));
    s.put(
        "UnsubscribeFromPartitionContentsRequest",
        () -> new UnsubscribeFromPartitionContentsRequest("q-1", "partition-1"));
    s.put(
        "UnsubscribeFromPartitionContentsResponse",
        () -> new UnsubscribeFromPartitionContentsResponse("q-1"));
    // Continued chunks
    s.put(
        "ContinuedCommand",
        () -> withInfo(new ContinuedCommand("cmd-1", chunk("node-2", "node-1"), false, 1)));
    s.put(
        "ContinuedEvent",
        () -> withSource(new ContinuedEvent(4, chunk("node-2", "node-1"), true, 2, 3)));
    s.put(
        "ContinuedQueryResponse",
        () -> new ContinuedQueryResponse("q-1", chunk("node-2", "node-1"), true, 1));
    return s;
  }

  // ===================================================================
  // Custom messages
  // ===================================================================

  private static JsonObject customContent() {
    JsonObject content = new JsonObject();
    content.addProperty("myMember", "value");
    JsonObject nested = new JsonObject();
    nested.addProperty("count", 3);
    content.add("myObject", nested);
    return content;
  }

  static Stream<Object[]> customMessages() {
    CustomCommand command =
        withInfo(new CustomCommand("cmd-1", "Custom_myCommand", customContent()));
    CustomEvent event = withSource(new CustomEvent(1, "Custom_myEvent", customContent()));
    CustomQuery query = new CustomQuery("q-1", "Custom_myQuery", customContent());
    query.additionalInfos.add(info());
    CustomQueryResponse response =
        new CustomQueryResponse("q-1", "Custom_myQuery", customContent());
    return Stream.of(
        new Object[] {"CustomCommand", command},
        new Object[] {"CustomEvent", event},
        new Object[] {"CustomQueryRequest", query},
        new Object[] {"CustomQueryResponse", response});
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("customMessages")
  void customMessageValidatesAgainstSchema(String definition, Object message) {
    String json = SERIALIZATION.serialize(message);
    assertValid(definition, json);
    JsonObject object = JsonParser.parseString(json).getAsJsonObject();
    assertEquals("value", object.get("myMember").getAsString());
    Object readBack = SERIALIZATION.deserialize(json);
    assertNotNull(readBack, "Unable to read back " + json);
    // A custom response is read as a query, as the two cannot be told apart
    Class<?> expected =
        message instanceof CustomQueryResponse ? CustomQuery.class : message.getClass();
    assertSame(expected, readBack.getClass());
    Object normalized =
        message instanceof CustomQueryResponse ? ((CustomQuery) readBack).toResponse() : readBack;
    assertEquals(
        JsonParser.parseString(json), JsonParser.parseString(SERIALIZATION.serialize(normalized)));
  }

  @Test
  void compositeCommandPartsCanBeCustomCommands() {
    CompositeCommand composite =
        new CompositeCommand(
            "cmd-1",
            new ArrayList<>(
                Arrays.asList(
                    new CustomCommand("cmd-2", "Custom_myCommand", customContent()),
                    new DeleteProperty("cmd-3", "node-1", PROPERTY))));
    String json = SERIALIZATION.serialize(composite);
    assertValid("CompositeCommand", json);
    CompositeCommand readBack = (CompositeCommand) SERIALIZATION.deserialize(json);
    assertInstanceOf(CustomCommand.class, readBack.parts.get(0));
    assertInstanceOf(DeleteProperty.class, readBack.parts.get(1));
  }
}
