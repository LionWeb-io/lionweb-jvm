package io.lionweb.client.delta.messages.queries;

import io.lionweb.client.delta.messages.DeltaQuery;
import org.jetbrains.annotations.NotNull;

/** Request to be informed about partition creation and/or deletion events. */
public class InformAboutChangingPartitionsRequest extends DeltaQuery {
  /** Whether the client wants to be notified about newly created partitions. */
  public boolean creation;

  /** Whether the client wants to be notified about deleted partitions. */
  public boolean deletion;

  /** The maximum depth of the node tree to include in notifications. */
  public int depthLimit;

  public InformAboutChangingPartitionsRequest(@NotNull String queryId) {
    super(queryId);
  }

  /**
   * @param creation whether the client wants to be notified about newly created partitions
   * @param deletion whether the client wants to be notified about deleted partitions
   * @param depthLimit the depth of the new partitions received (0 = the partition nodes only)
   */
  public InformAboutChangingPartitionsRequest(
      @NotNull String queryId, boolean creation, boolean deletion, int depthLimit) {
    super(queryId);
    if (depthLimit < 0) {
      throw new IllegalArgumentException("depthLimit must be non-negative");
    }
    this.creation = creation;
    this.deletion = deletion;
    this.depthLimit = depthLimit;
  }

  @Override
  public String toString() {
    return "InformAboutChangingPartitionsRequest{"
        + "creation="
        + creation
        + ", deletion="
        + deletion
        + ", depthLimit="
        + depthLimit
        + ", queryId='"
        + queryId
        + '\''
        + '}';
  }
}
