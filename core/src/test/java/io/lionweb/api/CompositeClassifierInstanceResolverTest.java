package io.lionweb.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class CompositeClassifierInstanceResolverTest {

  @Test
  public void emptyCompositeClassifier() {
    CompositeClassifierInstanceResolver instanceResolver =
        new CompositeClassifierInstanceResolver();
    assertEquals(null, instanceResolver.resolve("Foo"));
    assertEquals("CompositeClassifierInstanceResolver([])", instanceResolver.toString());
  }
}
