package io.lionweb.emf;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.emf.mapping.EAttributeTypeHandler;
import io.lionweb.emf.mapping.EAttributeTypeHandlerRegistry;
import io.lionweb.emf.mapping.LanguageEntitiesToEElementsMapping;
import io.lionweb.model.ClassifierInstanceUtils;
import io.lionweb.model.Node;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.eclipse.emf.ecore.*;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.impl.ResourceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests the registration of {@link EAttributeTypeHandler}s for additional EAttribute types. */
public class EMFAttributeTypeHandlersTest {

  private EPackage ePackage;
  private EClass productEClass;
  private EClass parcelEClass;
  private EAttribute nameEAttribute;
  private EAttribute quantityEAttribute;
  private EAttribute availableEAttribute;
  private EAttribute weightEAttribute;
  private EAttribute measuresEAttribute;
  private EDataType moneyEDataType;
  private EAttribute priceEAttribute;

  @BeforeEach
  public void setUp() {
    EcoreFactory factory = EcoreFactory.eINSTANCE;
    ePackage = factory.createEPackage();
    ePackage.setName("shop");
    ePackage.setNsPrefix("shop");
    ePackage.setNsURI("http://lionweb.io/test/shop");

    moneyEDataType = factory.createEDataType();
    moneyEDataType.setName("Money");
    moneyEDataType.setInstanceClass(BigDecimal.class);
    ePackage.getEClassifiers().add(moneyEDataType);

    productEClass = factory.createEClass();
    productEClass.setName("Product");
    ePackage.getEClassifiers().add(productEClass);

    nameEAttribute = addAttribute("name", EcorePackage.eINSTANCE.getEString());
    quantityEAttribute = addAttribute("quantity", EcorePackage.eINSTANCE.getEInt());
    availableEAttribute = addAttribute("available", EcorePackage.eINSTANCE.getEBoolean());
    priceEAttribute = addAttribute("price", moneyEDataType);

    // EDouble attributes are never null (their default value is 0.0), so we keep them in a separate
    // EClass
    parcelEClass = factory.createEClass();
    parcelEClass.setName("Parcel");
    ePackage.getEClassifiers().add(parcelEClass);
    weightEAttribute = addAttribute(parcelEClass, "weight", EcorePackage.eINSTANCE.getEDouble());
    measuresEAttribute =
        addAttribute(parcelEClass, "measures", EcorePackage.eINSTANCE.getEDouble());
    measuresEAttribute.setUpperBound(ETypedElement.UNBOUNDED_MULTIPLICITY);
    measuresEAttribute.setUnique(false);
  }

  private EAttribute addAttribute(String name, EDataType type) {
    return addAttribute(productEClass, name, type);
  }

  private EAttribute addAttribute(EClass eClass, String name, EDataType type) {
    EAttribute eAttribute = EcoreFactory.eINSTANCE.createEAttribute();
    eAttribute.setName(name);
    eAttribute.setEType(type);
    eClass.getEStructuralFeatures().add(eAttribute);
    return eAttribute;
  }

  private EObject createParcel(double weight, List<Double> measures) {
    EObject parcel = ePackage.getEFactoryInstance().create(parcelEClass);
    parcel.eSet(weightEAttribute, weight);
    parcel.eSet(measuresEAttribute, measures);
    return parcel;
  }

  private LanguageEntitiesToEElementsMapping createMapping() {
    LanguageEntitiesToEElementsMapping mapping =
        new LanguageEntitiesToEElementsMapping(LionWebVersion.v2023_1);
    // EDouble is not mapped by default: we map it to a PrimitiveType of our language
    new EMFMetamodelImporter(mapping).importEPackage(ePackage);
    return mapping;
  }

  private EObject createProduct() {
    EObject product = ePackage.getEFactoryInstance().create(productEClass);
    product.eSet(nameEAttribute, "Coffee");
    product.eSet(quantityEAttribute, 3);
    product.eSet(availableEAttribute, true);
    return product;
  }

  private EMFModelImporter createImporter(LanguageEntitiesToEElementsMapping mapping) {
    EMFModelImporter importer = new EMFModelImporter(mapping);
    importer.getNodeInstantiator().enableDynamicNodes();
    return importer;
  }

  @Test
  public void defaultTypesAreSupportedOutOfTheBox() {
    EAttributeTypeHandlerRegistry registry = new EAttributeTypeHandlerRegistry();
    assertTrue(registry.canHandle(EcorePackage.eINSTANCE.getEInt()));
    assertTrue(registry.canHandle(EcorePackage.eINSTANCE.getEString()));
    assertTrue(registry.canHandle(EcorePackage.eINSTANCE.getEBoolean()));
    assertFalse(registry.canHandle(EcorePackage.eINSTANCE.getEDouble()));
    assertFalse(
        new EAttributeTypeHandlerRegistry(false).canHandle(EcorePackage.eINSTANCE.getEInt()));

    LanguageEntitiesToEElementsMapping mapping = createMapping();
    Resource resource = new ResourceImpl();
    resource.getContents().add(createProduct());
    List<Node> nodes = createImporter(mapping).importResource(resource);

    Node product = nodes.get(0);
    assertEquals("Coffee", ClassifierInstanceUtils.getPropertyValueByName(product, "name"));
    assertEquals(3, ClassifierInstanceUtils.getPropertyValueByName(product, "quantity"));
    assertEquals(true, ClassifierInstanceUtils.getPropertyValueByName(product, "available"));
    assertNull(ClassifierInstanceUtils.getPropertyValueByName(product, "price"));

    EObject exported = new EMFModelExporter(mapping).exportResource(nodes).getContents().get(0);
    assertEquals("Coffee", exported.eGet(nameEAttribute));
    assertEquals(3, exported.eGet(quantityEAttribute));
    assertEquals(true, exported.eGet(availableEAttribute));
  }

  @Test
  public void unsupportedTypeFailsClearly() {
    Resource resource = new ResourceImpl();
    resource.getContents().add(createParcel(1.5, Arrays.asList(1.0)));

    UnsupportedOperationException e =
        assertThrows(
            UnsupportedOperationException.class,
            () -> createImporter(createMapping()).importResource(resource));
    assertTrue(e.getMessage().contains("Unsupported type EDouble for EAttribute weight"));
    assertTrue(e.getMessage().contains("EAttributeTypeHandler"));
  }

  @Test
  public void registeredHandlerForEDoubleMakesTheRoundTripWork() {
    Resource resource = new ResourceImpl();
    resource.getContents().add(createProduct());
    resource.getContents().add(createParcel(1.5, Arrays.asList(2.0, 0.25, 2.0)));

    // The same registry is shared by the importer and the exporter
    EAttributeTypeHandlerRegistry registry =
        new EAttributeTypeHandlerRegistry()
            .register(EAttributeTypeHandler.asString(EcorePackage.eINSTANCE.getEDouble()));
    LanguageEntitiesToEElementsMapping mapping = createMapping();
    EMFModelImporter importer = createImporter(mapping);
    importer.setAttributeTypeHandlers(registry);
    List<Node> nodes = importer.importResource(resource);

    assertEquals(2, nodes.size());
    assertEquals("Coffee", ClassifierInstanceUtils.getPropertyValueByName(nodes.get(0), "name"));
    Node parcelNode = nodes.get(1);
    assertEquals("1.5", ClassifierInstanceUtils.getPropertyValueByName(parcelNode, "weight"));
    assertEquals(
        Arrays.asList("2.0", "0.25", "2.0"),
        ClassifierInstanceUtils.getChildrenByContainmentName(parcelNode, "measures").stream()
            .map(
                n ->
                    ClassifierInstanceUtils.getPropertyValueByName(
                        n, EMFMetamodelImporter.MULTIPLE_ATTRIBUTE_HOLDER_PROPERTY_NAME))
            .collect(Collectors.toList()));

    EMFModelExporter exporter = new EMFModelExporter(mapping);
    exporter.setAttributeTypeHandlers(registry);
    Resource exportedResource = exporter.exportResource(nodes);
    assertEquals(2, exportedResource.getContents().size());
    EObject exportedProduct = exportedResource.getContents().get(0);
    assertSame(productEClass, exportedProduct.eClass());
    assertEquals("Coffee", exportedProduct.eGet(nameEAttribute));
    assertEquals(3, exportedProduct.eGet(quantityEAttribute));
    assertEquals(true, exportedProduct.eGet(availableEAttribute));
    EObject exportedParcel = exportedResource.getContents().get(1);
    assertSame(parcelEClass, exportedParcel.eClass());
    assertEquals(1.5, exportedParcel.eGet(weightEAttribute));
    assertEquals(Arrays.asList(2.0, 0.25, 2.0), exportedParcel.eGet(measuresEAttribute));
  }

  @Test
  public void registeredHandlerForCustomEDataTypeMakesTheRoundTripWork() {
    EObject product = createProduct();
    product.eSet(priceEAttribute, new BigDecimal("12.50"));
    Resource resource = new ResourceImpl();
    resource.getContents().add(product);

    EAttributeTypeHandler moneyHandler =
        EAttributeTypeHandler.of(
            moneyEDataType,
            emfValue -> "EUR " + ((BigDecimal) emfValue).toPlainString(),
            lionWebValue -> new BigDecimal(((String) lionWebValue).substring("EUR ".length())));
    LanguageEntitiesToEElementsMapping mapping = createMapping();
    List<Node> nodes =
        createImporter(mapping).registerAttributeTypeHandler(moneyHandler).importResource(resource);

    assertEquals(
        "EUR 12.50", ClassifierInstanceUtils.getPropertyValueByName(nodes.get(0), "price"));

    EObject exported =
        new EMFModelExporter(mapping)
            .registerAttributeTypeHandler(moneyHandler)
            .exportResource(nodes)
            .getContents()
            .get(0);
    assertEquals(new BigDecimal("12.50"), exported.eGet(priceEAttribute));
  }

  @Test
  public void laterHandlersOverrideDefaultOnes() {
    Resource resource = new ResourceImpl();
    resource.getContents().add(createProduct());

    EMFModelImporter importer = createImporter(createMapping());
    importer.registerAttributeTypeHandler(
        EAttributeTypeHandler.of(
            EcorePackage.eINSTANCE.getEString(),
            v -> ((String) v).toUpperCase(Locale.ROOT),
            v -> ((String) v).toLowerCase(Locale.ROOT)));
    Node product = importer.importResource(resource).get(0);
    assertEquals("COFFEE", ClassifierInstanceUtils.getPropertyValueByName(product, "name"));
    assertEquals(3, ClassifierInstanceUtils.getPropertyValueByName(product, "quantity"));
  }
}
