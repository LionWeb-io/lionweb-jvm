package io.lionweb.serialization.refsmm;

import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Language;
import io.lionweb.language.Reference;

public class RefsLanguage extends Language {
  // The concepts are created before INSTANCE, so that its constructor can add them. We do not pass
  // INSTANCE to them as it is still null at this point.
  public static final Concept CONTAINER_NODE =
      new Concept(null, "Container", "RefsMM_Container").setKey("RefsMM_Container");
  public static final Concept REF_NODE =
      new Concept(null, "Ref", "RefsMM_Ref").setKey("RefsMM_Ref");
  public static final RefsLanguage INSTANCE = new RefsLanguage();

  private RefsLanguage() {
    setID("Refs");
    setKey("Refs");
    setName("Refs");
    setVersion("1");

    addElement(CONTAINER_NODE);
    addElement(REF_NODE);

    CONTAINER_NODE.addFeature(
        Containment.createOptional("contained", CONTAINER_NODE)
            .setID("RefsMM_Container_contained")
            .setKey("RefsMM_Container_contained"));

    REF_NODE.addFeature(
        Reference.createOptional("referred", REF_NODE)
            .setID("RefsMM_Ref_referred")
            .setKey("RefsMM_Ref_referred"));
  }
}
