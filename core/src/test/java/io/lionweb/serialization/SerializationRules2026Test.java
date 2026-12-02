package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.language.Concept;
import io.lionweb.language.Language;
import io.lionweb.language.Reference;
import io.lionweb.model.Node;
import io.lionweb.model.ReferenceValue;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedReferenceValue;
import io.lionweb.validation.ChunkValidator;
import io.lionweb.validation.ValidationResult;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Rules introduced by the 2026.1 serialization specification, section 6.1. */
public class SerializationRules2026Test {

  private static final LionWebVersion V = LionWebVersion.v2026_1;
  private static final String BOTH_NULL = "neither reference nor resolveInfo";

  private Language language(boolean abstractConcept) {
    Language l = new Language(V, "myLanguage");
    l.setID("myLanguage-id");
    l.setKey("myLanguage");
    l.setVersion("2");
    Concept c = new Concept(V, "MyConcept");
    c.setID("myConceptId");
    c.setKey("myConceptId");
    c.setAbstract(abstractConcept);
    l.addElement(c);
    Reference r = Reference.createMultiple(V, "ref", c);
    r.setID("refId");
    r.setKey("refId");
    c.addFeature(r);
    return l;
  }

  private SerializationChunk fixture(String name) throws Exception {
    try (InputStream is =
        getClass().getResourceAsStream("/specification/2026.1/serialization/" + name + ".json")) {
      assertNotNull(is, name);
      return new LowLevelJsonSerialization()
          .deserializeSerializationBlock(new InputStreamReader(is, StandardCharsets.UTF_8));
    }
  }

  private static final String CHUNK =
      "{\"serializationFormatVersion\":\"2026.1\",\"languages\":[{\"key\":\"myLanguage\",\"version\":\"2\"}],"
          + "\"nodes\":[{\"id\":\"a\",\"classifier\":{\"language\":\"myLanguage\",\"version\":\"2\",\"key\":\"myConceptId\"},"
          + "\"properties\":[],\"containments\":[],\"references\":[{\"reference\":{\"language\":\"myLanguage\",\"version\":\"2\",\"key\":\"refId\"},"
          + "\"targets\":[%s]}],\"annotations\":[],\"parent\":null},"
          + "{\"id\":\"b\",\"classifier\":{\"language\":\"myLanguage\",\"version\":\"2\",\"key\":\"myConceptId\"},"
          + "\"properties\":[],\"containments\":[],\"references\":[],\"annotations\":[],\"parent\":null}]}";

  private JsonSerialization serialization(boolean abstractConcept) {
    JsonSerialization js = SerializationProvider.getStandardJsonSerialization(V);
    js.registerLanguage(language(abstractConcept));
    js.enableDynamicNodes();
    return js;
  }

  private static boolean hasBothNullIssue(ValidationResult result) {
    return result.getIssues().stream().anyMatch(i -> i.getMessage().contains(BOTH_NULL));
  }

  // 4.4.4: reference and resolveInfo must not both be null

  @Test
  public void validatorReportsBothNullReferenceTarget() throws Exception {
    ValidationResult result = new ChunkValidator().validate(fixture("reference-variants"));
    assertEquals(
        1,
        result.getIssues().stream().filter(i -> i.getMessage().contains(BOTH_NULL)).count(),
        result.getIssues().toString());
  }

  @Test
  public void validatorAcceptsTargetsWithAtLeastOneOfReferenceAndResolveInfo() {
    SerializedClassifierInstance n = new SerializedClassifierInstance();
    n.setID("a");
    n.setClassifier(MetaPointer.get("l", "1", "c"));
    n.unsafeAppendReferenceValue(
        new SerializedReferenceValue(
            MetaPointer.get("l", "1", "r"),
            Arrays.asList(
                new SerializedReferenceValue.Entry("b", null),
                new SerializedReferenceValue.Entry(null, "x"),
                new SerializedReferenceValue.Entry("b", "x"))));
    ChunkValidator.Session s = new ChunkValidator().startValidation();
    s.setSerializationFormatVersion("2026.1");
    s.addNode(n);
    assertFalse(hasBothNullIssue(s.finish()));
  }

  @Test
  public void readerStaysTolerantWithBothNullReferenceTargets() {
    JsonSerialization js = serialization(false);
    List<Node> nodes =
        js.deserializeToNodes(String.format(CHUNK, "{\"resolveInfo\":null,\"reference\":null}"));
    assertEquals(2, nodes.size());
    Reference r = (Reference) nodes.get(0).getClassifier().getFeatureByName("ref");
    assertEquals(1, nodes.get(0).getReferenceValues(r).size());
  }

  @Test
  public void serializerNeverWritesBothNullReferenceTargets() {
    JsonSerialization js = serialization(false);
    Concept c = (Concept) language(false).getElementByName("MyConcept");
    Reference r = c.getReferenceByName("ref");
    DynamicNode a = new DynamicNode("a", c);
    DynamicNode b = new DynamicNode("b", c);
    a.addReferenceValue(r, new ReferenceValue(null, null));
    a.addReferenceValue(r, new ReferenceValue(b, null));
    a.addReferenceValue(r, new ReferenceValue(null, "only resolve info"));
    SerializationChunk chunk = js.serializeNodesToSerializationChunk(a);
    List<SerializedReferenceValue.Entry> entries =
        chunk.getClassifierInstances().get(0).getReferences().get(0).getValue();
    assertEquals(2, entries.size());
    assertEquals("b", entries.get(0).getReference());
    assertEquals("only resolve info", entries.get(1).getResolveInfo());
    assertFalse(hasBothNullIssue(new ChunkValidator().validate(chunk)));
  }

  @Test
  public void nullReferencesPolicyDoesNotProduceBothNullTargetsWhenWriting() {
    JsonSerialization js = serialization(false);
    js.setUnavailableReferenceTargetPolicy(UnavailableNodePolicy.NULL_REFERENCES);
    List<Node> nodes =
        js.deserializeToNodes(
            String.format(CHUNK, "{\"resolveInfo\":null,\"reference\":\"missing\"}"));
    SerializationChunk chunk = js.serializeNodesToSerializationChunk(nodes.get(0));
    assertTrue(chunk.getClassifierInstances().get(0).getReferences().get(0).getValue().isEmpty());
    assertFalse(hasBothNullIssue(new ChunkValidator().validate(chunk)));
  }

  // 4.4.4: reference takes precedence over resolveInfo

  @Test
  public void referenceTakesPrecedenceOverResolveInfo() {
    JsonSerialization js = serialization(false);
    List<Node> nodes =
        js.deserializeToNodes(
            String.format(CHUNK, "{\"resolveInfo\":\"misleading\",\"reference\":\"b\"}"));
    Node a = nodes.get(0);
    Reference r = (Reference) a.getClassifier().getFeatureByName("ref");
    ReferenceValue rv = a.getReferenceValues(r).get(0);
    assertSame(nodes.get(1), rv.getReferred());
    assertEquals("misleading", rv.getResolveInfo());
  }

  // 4.4: classifier must not be an abstract concept

  @Test
  public void abstractConceptCannotBeTheClassifierOfANode() {
    JsonSerialization js = serialization(true);
    UnresolvedClassifierException e =
        assertThrows(
            UnresolvedClassifierException.class,
            () -> js.deserializeToNodes(String.format(CHUNK, "")));
    assertTrue(e.getMessage().contains("abstract"), e.getMessage());
  }

  @Test
  public void concreteConceptIsStillResolved() {
    assertEquals(2, serialization(false).deserializeToNodes(String.format(CHUNK, "")).size());
  }

  @Test
  public void classifierResolverDistinguishesAbstractFromUnknown() {
    ClassifierResolver resolver = new ClassifierResolver().registerLanguage(language(true));
    MetaPointer mp = MetaPointer.get("myLanguage", "2", "myConceptId");
    assertTrue(
        assertThrows(UnresolvedClassifierException.class, () -> resolver.resolveClassifier(mp))
            .getMessage()
            .contains("abstract"));
    assertTrue(
        assertThrows(UnresolvedClassifierException.class, () -> resolver.resolveConcept(mp))
            .getMessage()
            .contains("abstract"));
  }

  // 4.4.6: parent is null only for roots

  @Test
  public void validatorReportsContainedNodeWithNullParentWithoutFailing() throws Exception {
    SerializationChunk chunk = fixture("containment-variants");
    for (SerializedClassifierInstance n : chunk.getClassifierInstances()) {
      if (n.getID().equals("cdd")) {
        n.setParentNodeID(null);
      }
    }
    ValidationResult result = new ChunkValidator().validate(chunk);
    assertTrue(
        result.getIssues().stream()
            .anyMatch(
                i ->
                    i.getMessage()
                        .contains("cdd is listed as child of ccc but it has as parent null")),
        result.getIssues().toString());
  }

  // 5: examples of the specification

  @Test
  public void specificationExamplesAreReadableAndValid() throws Exception {
    for (String name :
        Arrays.asList(
            "minimal",
            "minimal-node",
            "property-variants",
            "containment-variants",
            "annotation-variants")) {
      ValidationResult result = new ChunkValidator().validate(fixture(name));
      assertTrue(result.isSuccessful(), name + ": " + result.getIssues());
    }
  }

  @Test
  public void specificationReferenceExampleIsReadable() throws Exception {
    SerializationChunk chunk = fixture("reference-variants");
    assertEquals(2, chunk.getClassifierInstances().size());
    assertEquals(5, chunk.getClassifierInstances().get(0).getReferences().size());
  }
}
