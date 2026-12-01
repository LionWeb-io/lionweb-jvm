package io.lionweb.emf.mapping;

import java.util.Objects;
import java.util.function.Function;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.eclipse.emf.ecore.EDataType;

/**
 * Defines how the values of EAttributes typed by some {@link EDataType}s are converted between EMF
 * and LionWeb. It is used by {@link io.lionweb.emf.EMFModelImporter} (EMF &rarr; LionWeb) and by
 * {@link io.lionweb.emf.EMFModelExporter} (LionWeb &rarr; EMF).
 *
 * <p>Handlers are registered in an {@link EAttributeTypeHandlerRegistry}. Null values are never
 * passed to the conversion methods: they are always kept as null.
 *
 * <p>Note that the handler only converts values: the mapping between the EDataType and the LionWeb
 * DataType used for the corresponding Property is defined by {@link
 * LanguageEntitiesToEElementsMapping}.
 */
public interface EAttributeTypeHandler {

  /** Return true if this handler can convert the values of the given EDataType. */
  boolean canHandle(@Nonnull EDataType eDataType);

  /**
   * Convert the value of an EAttribute (or one of the values, for EAttributes with multiplicity
   * many) into the value to be stored in the corresponding LionWeb Property.
   */
  @Nullable
  Object toLionWeb(@Nonnull EDataType eDataType, @Nonnull Object emfValue);

  /**
   * Convert the value of a LionWeb Property into the value to be set in the corresponding
   * EAttribute (or one of the values, for EAttributes with multiplicity many).
   */
  @Nullable
  Object toEMF(@Nonnull EDataType eDataType, @Nonnull Object lionWebValue);

  /**
   * Create a handler for a single EDataType, using the given functions to convert the values.
   *
   * @param eDataType the EDataType handled
   * @param toLionWeb conversion from EMF values to LionWeb values
   * @param toEMF conversion from LionWeb values to EMF values
   */
  static @Nonnull EAttributeTypeHandler of(
      @Nonnull EDataType eDataType,
      @Nonnull Function<Object, Object> toLionWeb,
      @Nonnull Function<Object, Object> toEMF) {
    Objects.requireNonNull(eDataType, "eDataType should not be null");
    Objects.requireNonNull(toLionWeb, "toLionWeb should not be null");
    Objects.requireNonNull(toEMF, "toEMF should not be null");
    return new EAttributeTypeHandler() {
      @Override
      public boolean canHandle(@Nonnull EDataType candidate) {
        return eDataType.equals(candidate);
      }

      @Override
      public @Nullable Object toLionWeb(@Nonnull EDataType type, @Nonnull Object emfValue) {
        return toLionWeb.apply(emfValue);
      }

      @Override
      public @Nullable Object toEMF(@Nonnull EDataType type, @Nonnull Object lionWebValue) {
        return toEMF.apply(lionWebValue);
      }
    };
  }

  /**
   * Create a handler for a single EDataType, which keeps the values unchanged: the same Java
   * objects are used in EMF and in LionWeb.
   */
  static @Nonnull EAttributeTypeHandler identity(@Nonnull EDataType eDataType) {
    return of(eDataType, Function.identity(), Function.identity());
  }

  /**
   * Create a handler for a single EDataType, which represents the values in LionWeb as strings. The
   * conversion uses the EFactory of the EDataType's EPackage ({@link
   * org.eclipse.emf.ecore.EFactory#convertToString(EDataType, Object)} and {@link
   * org.eclipse.emf.ecore.EFactory#createFromString(EDataType, String)}), so it works for the
   * EDataTypes of Ecore (e.g., EDouble, ELong, EDate) and for custom EDataTypes whose EFactory
   * supports these conversions.
   */
  static @Nonnull EAttributeTypeHandler asString(@Nonnull EDataType eDataType) {
    Objects.requireNonNull(eDataType, "eDataType should not be null");
    return of(
        eDataType,
        emfValue ->
            eDataType.getEPackage().getEFactoryInstance().convertToString(eDataType, emfValue),
        lionWebValue ->
            eDataType
                .getEPackage()
                .getEFactoryInstance()
                .createFromString(eDataType, lionWebValue.toString()));
  }
}
