package io.lionweb.client.languages;

import io.lionweb.LionWebVersion;
import io.lionweb.language.*;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A small language used by the functional tests. {@link #forVersion(LionWebVersion)} gives the
 * language defined with a given LionWeb version; the static fields hold the 2023.1 one.
 */
public class PropertiesLanguage {
  private static final Map<LionWebVersion, PropertiesLanguage> INSTANCES =
      new ConcurrentHashMap<>();

  public static final Concept propertiesPartition;
  public static final Concept propertiesFile;
  public static final Concept property;
  public static final Language propertiesLanguage;

  static {
    PropertiesLanguage v2023 = forVersion(LionWebVersion.v2023_1);
    propertiesPartition = v2023.getPartition();
    propertiesFile = v2023.getFile();
    property = v2023.getProperty();
    propertiesLanguage = v2023.getLanguage();
  }

  private final LionWebVersion lionWebVersion;
  private final Language language;
  private final Concept partition;
  private final Concept file;
  private final Concept propertyConcept;

  public static PropertiesLanguage forVersion(LionWebVersion lionWebVersion) {
    return INSTANCES.computeIfAbsent(lionWebVersion, PropertiesLanguage::new);
  }

  private PropertiesLanguage(LionWebVersion lionWebVersion) {
    this.lionWebVersion = lionWebVersion;
    // Create language
    String name = "Properties";
    String cleanedName = name.toLowerCase(Locale.ROOT).replace(".", "_");
    language = new Language(lionWebVersion, name);
    language.setID("language-" + cleanedName + "-id");
    language.setVersion("1");
    language.setKey("language-" + cleanedName + "-key");

    // Create concepts
    partition = createConcept(language, "PropertiesPartition");
    partition.setPartition(true);
    file = createConcept(language, "PropertiesFile");
    propertyConcept = createConcept(language, "Property");

    // Register concept features
    addContainment(partition, "files", file, Multiplicity.ZERO_TO_MANY);
    Property filePath = new Property(lionWebVersion, "path");
    filePath.setID(file.getID() + "-path");
    filePath.setKey(file.getKey() + "-path");
    filePath.setType(LionCoreBuiltins.getString(lionWebVersion));
    file.addFeature(filePath);

    addContainment(file, "properties", propertyConcept, Multiplicity.ZERO_TO_MANY);
    propertyConcept.addImplementedInterface(LionCoreBuiltins.getINamed(lionWebVersion));
  }

  public LionWebVersion getLionWebVersion() {
    return lionWebVersion;
  }

  public Language getLanguage() {
    return language;
  }

  public Concept getPartition() {
    return partition;
  }

  public Concept getFile() {
    return file;
  }

  public Concept getProperty() {
    return propertyConcept;
  }

  private static Concept createConcept(Language language, String name) {
    Concept concept =
        new Concept(
            language,
            name,
            language.getID().replace("language-", "").replace("-id", "") + "-" + name + "-id");
    concept.setKey(
        language.getKey().replace("language-", "").replace("-key", "") + "-" + name + "-key");
    language.addElement(concept);
    return concept;
  }

  private Containment addContainment(
      Classifier<?> owner, String name, Classifier<?> target, Multiplicity multiplicity) {
    Containment containment = new Containment(lionWebVersion);
    containment.setName(name);
    containment.setID(owner.getID().replace("-id", "") + "-" + name + "-id");
    containment.setKey(owner.getKey().replace("-key", "") + "-" + name + "-key");
    containment.setType(target);
    containment.setOptional(multiplicity.optional);
    containment.setMultiple(multiplicity.multiple);
    owner.addFeature(containment);
    return containment;
  }

  public enum Multiplicity {
    OPTIONAL(true, false),
    SINGLE(false, false),
    ZERO_TO_MANY(true, true),
    ONE_TO_MANY(false, true);

    public final boolean optional;
    public final boolean multiple;

    Multiplicity(boolean optional, boolean multiple) {
      this.optional = optional;
      this.multiple = multiple;
    }
  }
}
