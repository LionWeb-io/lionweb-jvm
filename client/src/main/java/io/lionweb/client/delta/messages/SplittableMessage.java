package io.lionweb.client.delta.messages;

/**
 * Implemented by the delta messages that the LionWeb Delta protocol (2026.1) allows to be split
 * into several parts, i.e. the messages carrying an optional {@code split} member. When {@code
 * split} is true, the message is followed by {@code Continued*} messages carrying the remaining
 * nodes. The {@code split} member is only written on the wire when true.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html">LionWeb Delta API
 *     specification</a>
 */
public interface SplittableMessage {
  /** Whether more parts of this message follow in {@code Continued*} messages. */
  boolean isSplit();
}
