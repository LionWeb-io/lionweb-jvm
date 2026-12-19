package io.lionweb.language;

import io.lionweb.LionWebVersion;
import io.lionweb.model.impl.M3Node;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A type of value which has not a relevant identity in the context of a model.
 *
 * <p>A Currency or a Date type are possible DataTypes.
 *
 * @see org.eclipse.emf.ecore.EDataType Ecore equivalent <code>EDataType</code>
 * @see <a
 *     href="http://127.0.0.1:63320/node?ref=r%3A00000000-0000-4000-0000-011c89590292%28jetbrains.mps.lang.structure.structure%29%2F1082978164218">MPS
 *     equivalent <i>DataTypeDeclaration</i> in local MPS</a>
 * @see org.jetbrains.mps.openapi.language.SDataType MPS equivalent <i>SDataType</i> in SModel
 */
// The raw bound of T is part of the public API: making it M3Node<?> would break subclasses
// declared with a raw bound.
@SuppressWarnings("rawtypes")
public abstract class DataType<T extends M3Node> extends LanguageEntity<T> {
  public DataType() {
    super();
  }

  public DataType(@Nonnull LionWebVersion lionWebVersion) {
    super(lionWebVersion);
  }

  public DataType(@Nonnull LionWebVersion lionWebVersion, @Nonnull String id) {
    super(lionWebVersion);
    setID(id);
  }

  public DataType(@Nonnull String id) {
    super();
    setID(id);
  }

  public DataType(@Nullable Language language, @Nullable String name, @Nonnull String id) {
    super(language, name, id);
  }
}
