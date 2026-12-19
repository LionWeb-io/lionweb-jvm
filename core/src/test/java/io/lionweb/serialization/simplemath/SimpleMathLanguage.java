package io.lionweb.serialization.simplemath;

import io.lionweb.language.*;

public class SimpleMathLanguage extends Language {
  // The concepts are created before INSTANCE, so that its constructor can add them. We do not pass
  // INSTANCE to them as it is still null at this point.
  public static final Concept INT_LITERAL =
      new Concept(null, "IntLiteral", "SimpleMath_IntLiteral").setKey("SimpleMath_IntLiteral");
  public static final Concept SUM =
      new Concept(null, "Sum", "SimpleMath_Sum").setKey("SimpleMath_Sum");
  public static final SimpleMathLanguage INSTANCE = new SimpleMathLanguage();

  private SimpleMathLanguage() {
    setID("SimpleMath");
    setKey("SimpleMath");
    setName("SimpleMath");
    setVersion("1");

    addElement(INT_LITERAL);
    addElement(SUM);

    SUM.addFeature(
        Containment.createRequired("left", INT_LITERAL)
            .setID("SimpleMath_Sum_left")
            .setKey("SimpleMath_Sum_left"));
    SUM.addFeature(
        Containment.createRequired("right", INT_LITERAL)
            .setID("SimpleMath_Sum_right")
            .setKey("SimpleMath_Sum_right"));

    INT_LITERAL.addFeature(
        Property.createRequired("value", LionCoreBuiltins.getInteger())
            .setID("SimpleMath_IntLiteral_value")
            .setKey("SimpleMath_IntLiteral_value"));
  }
}
