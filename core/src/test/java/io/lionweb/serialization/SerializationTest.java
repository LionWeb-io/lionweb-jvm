package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.lionweb.language.Concept;
import io.lionweb.language.Property;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.ModelComparator;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicNode;
import java.util.List;
import java.util.stream.Collectors;

/** Base class with some utility methods used by several tests. */
public abstract class SerializationTest {

  protected List<JsonObject> getNodesByConcept(JsonArray nodes, String conceptKey) {
    return nodes.asList().stream()
        .map(JsonElement::getAsJsonObject)
        .filter(
            e -> e.get("classifier").getAsJsonObject().get("key").getAsString().equals(conceptKey))
        .collect(Collectors.toList());
  }

  protected DynamicNode dynamicNodeByID(List<Node> nodes, String id) {
    return (DynamicNode) nodes.stream().filter(e -> id.equals(e.getID())).findFirst().get();
  }

  protected Concept conceptByID(List<Node> nodes, String id) {
    return (Concept) nodes.stream().filter(e -> id.equals(e.getID())).findFirst().get();
  }

  protected Property propertyByID(List<Node> nodes, String id) {
    return (Property) nodes.stream().filter(e -> id.equals(e.getID())).findFirst().get();
  }

  public void assertInstancesAreEquals(ClassifierInstance<?> a, ClassifierInstance<?> b) {
    ModelComparator modelComparator = new ModelComparator();
    ModelComparator.ComparisonResult comparisonResult = modelComparator.compare(a, b);
    if (!comparisonResult.areEquivalent()) {
      fail(comparisonResult.toString());
    }
  }
}
