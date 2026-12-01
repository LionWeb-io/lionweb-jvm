package io.lionweb.emf.mapping;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EcorePackage;

/**
 * Collection of {@link EAttributeTypeHandler}s, used by {@link io.lionweb.emf.EMFModelImporter} and
 * {@link io.lionweb.emf.EMFModelExporter} to convert the values of EAttributes.
 *
 * <p>By default it contains handlers for EInt, EString and EBoolean, which keep the values
 * unchanged. Additional handlers can be registered with {@link #register(EAttributeTypeHandler)}.
 * Handlers registered later take precedence over the ones registered earlier, so the default
 * handlers can also be overridden.
 *
 * <p>The same registry can be shared by an importer and an exporter.
 */
public class EAttributeTypeHandlerRegistry {

  private final List<EAttributeTypeHandler> handlers = new ArrayList<>();

  /** Create a registry containing the default handlers (for EInt, EString and EBoolean). */
  public EAttributeTypeHandlerRegistry() {
    this(true);
  }

  /**
   * @param registerDefaults whether the default handlers (for EInt, EString and EBoolean) should be
   *     registered
   */
  public EAttributeTypeHandlerRegistry(boolean registerDefaults) {
    if (registerDefaults) {
      register(EAttributeTypeHandler.identity(EcorePackage.eINSTANCE.getEInt()));
      register(EAttributeTypeHandler.identity(EcorePackage.eINSTANCE.getEString()));
      register(EAttributeTypeHandler.identity(EcorePackage.eINSTANCE.getEBoolean()));
    }
  }

  /**
   * Register a handler. It takes precedence over the handlers registered before it.
   *
   * @return this registry, to allow chaining calls
   */
  public @Nonnull EAttributeTypeHandlerRegistry register(@Nonnull EAttributeTypeHandler handler) {
    Objects.requireNonNull(handler, "handler should not be null");
    handlers.add(handler);
    return this;
  }

  /** Return the registered handlers, in order of registration. */
  public @Nonnull List<EAttributeTypeHandler> getHandlers() {
    return Collections.unmodifiableList(handlers);
  }

  /**
   * Return the handler for the given EDataType, or null if no registered handler supports it. When
   * several handlers support it, the last registered one is returned.
   */
  public @Nullable EAttributeTypeHandler findHandler(@Nonnull EDataType eDataType) {
    Objects.requireNonNull(eDataType, "eDataType should not be null");
    for (int i = handlers.size() - 1; i >= 0; i--) {
      EAttributeTypeHandler handler = handlers.get(i);
      if (handler.canHandle(eDataType)) {
        return handler;
      }
    }
    return null;
  }

  /** Return true if a registered handler supports the given EDataType. */
  public boolean canHandle(@Nonnull EDataType eDataType) {
    return findHandler(eDataType) != null;
  }

  /**
   * Return the handler for the type of the given EAttribute.
   *
   * @throws UnsupportedOperationException if no registered handler supports it
   */
  public @Nonnull EAttributeTypeHandler requireHandler(@Nonnull EAttribute eAttribute) {
    EDataType type = eAttribute.getEAttributeType();
    EAttributeTypeHandler handler = findHandler(type);
    if (handler == null) {
      throw new UnsupportedOperationException(
          "Unsupported type "
              + type.getName()
              + " for EAttribute "
              + eAttribute.getName()
              + ". Register an EAttributeTypeHandler to support it");
    }
    return handler;
  }
}
