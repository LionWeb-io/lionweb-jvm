# Intentional deviations from the specification

This document lists places where LionWeb JVM knowingly does not follow the
[LionWeb specification](https://lionweb.io/specification/), and explains why.

These are deliberate choices, not bugs. Divergences that we still intend to fix are tracked as
issues; the review against the 2024.1 specification is
[#458](https://github.com/LionWeb-io/lionweb-jvm/issues/458).

## Integer values are limited to 32 bits

Decided in [#458](https://github.com/LionWeb-io/lionweb-jvm/issues/458) and
[#462](https://github.com/LionWeb-io/lionweb-jvm/issues/462).

The [specification](https://lionweb.io/specification/2024.1/metametamodel/metametamodel.html#_primitive_types)
defines `Integer` with arbitrary length, and lets implementations refuse values they cannot
represent. LionWeb JVM represents `Integer` values as Java `int`. A serialized value outside the
32-bit signed range (from -2147483648 to 2147483647) is rejected with an error when it is read; it
is not truncated.

Supporting arbitrary length would mean using `BigInteger` for `Integer` properties. That would
change the API of every generated or hand-written node class with such properties, and make the
common case slower and heavier, for values that models rarely need.

## The JSON deserializer does not enforce the full chunk structure

Decided in [#463](https://github.com/LionWeb-io/lionweb-jvm/issues/463) after evaluating
[PR #526](https://github.com/LionWeb-io/lionweb-jvm/pull/526).

### What the specification asks

The [serialization specification](https://lionweb.io/specification/2024.1/serialization/serialization.html)
says a chunk must be rejected when:

- it contains members that the specification does not define, anywhere in the chunk;
- it contains duplicate JSON keys (this one is a SHOULD);
- node ids, meta-pointer keys or language keys are not valid identifiers, or language versions are empty;
- the `languages` list does not contain every language used in the chunk, or contains duplicates.

### What LionWeb JVM does

`LowLevelJsonSerialization` and `JsonSerialization` stay tolerant on read:

- Unspecified members are rejected only at the chunk root and inside `languages`. Elsewhere they
  are ignored, and the legacy `children` member of nodes is still accepted.
- With duplicate JSON keys, the last value wins silently.
- Ids, keys and versions are not validated while reading.
- Languages missing from the `languages` list are added automatically, and duplicates are dropped.

### Why

Deserialization is the hottest path of the library, and these checks are not free:

- As implemented in PR #526, they made the default deserialization path 9–40% slower end to end,
  and up to 1.47x slower in the low-level stage.
- A rewrite that did all the checks in a single pass still cost about 7% end to end, and 11–20% in
  the low-level stage. Most of what remains is likely the validation of identifier characters,
  which requires scanning every id, parent, child and reference-target string of every node.

The checks for unspecified members and for the `languages` list could be made nearly free. But
they bring the rest of the cost: a strict default rejects chunks that load fine today, so it breaks
existing users and stored data.

We also do not want two modes, one strict and one tolerant. That doubles the behaviour to test,
document and maintain, and the benefit is small: these are minor details of the format, and chunks
produced by this library already conform to the specification.

### If you need strict checking

Run `io.lionweb.validation.ChunkValidator` explicitly on the deserialized `SerializationChunk`. It
checks node ids, reference targets, meta-pointers, declared languages and duplicate node ids, and
you pay its cost only when you ask for it.

It cannot detect unspecified members or duplicate JSON keys, because these are lost when the JSON
is parsed. For the same reason it cannot see the languages that were added automatically or
dropped while reading.

## Reference targets without `reference` and `resolveInfo`, and non-root nodes with `parent: null`, are read and written

Decided in [#469](https://github.com/LionWeb-io/lionweb-jvm/issues/469).

The [2026.1 serialization specification](https://lionweb.io/specification/2026.1/serialization/serialization.html)
requires that `resolveInfo` and `reference` are not both null in a reference target (section 4.4.4),
and that `parent` is null only for root nodes (section 4.4.6). The deserializers do not enforce
these rules: a target with both null is read (the example of section 5.5 of the specification
itself contains one), and a node listed as child of another node but with `parent: null` is read
too. The serializer writes a target with both null as it is: dropping it would lose data and shift
the positions of the following targets, and refusing to serialize would break models that can be
built and read today (e.g., with the `NULL_REFERENCES` policy). `ChunkValidator` reports both
situations. Rejecting them while reading would make us fail on data other tools produce, and the
checks would add work to the hottest path of the library.

## Bulk API 2026.1: HTTP binding of command ids and additional infos

Decided in [#470](https://github.com/LionWeb-io/lionweb-jvm/issues/470).

The [2026.1 bulk API specification](https://lionweb.io/specification/2026.1/bulk/repo-access-api.html)
defines the parameters of the commands, but no HTTP binding. lionweb-repository, the reference
repository, has not adopted it yet: it still reports `messages` and ignores `commandId`. LionWeb
JVM stays compatible with it, and with clients of version 1.5.x or earlier, as follows.

### Command ids

- The client sends the command id of every bulk command in the `commandId` query parameter, like
  the other parameters (`depthLimit`, `count`, ...). It is generated unless the caller gives one.
- The specification says every command MUST carry a command id. The HTTP bulk server does not
  require it, as older clients do not send it, and does not check its format.
- The specification defines no command id in responses. The HTTP bulk server echoes the command
  id, when given, in a `commandId` member of the response.

### Additional infos

- The client sends the additional infos of a request as a JSON array in the `additionalInfos`
  query parameter. The body of `store` and `createPartitions` is the chunk itself (and the client
  streams it), so it cannot carry them without wrapping the chunk.
- The HTTP bulk server reports the additional infos of its responses under both `additionalInfos`
  (2026.1) and `messages` (2024.1, read by clients of version 1.5.x or earlier and by other 2024.1
  clients), with the same content. The `RepoVersion` message is the last one. The client reads
  `additionalInfos`, falling back to `messages`.
- The HTTP bulk server checks the additional infos of requests (a JSON array of objects with a
  `kind`; `distribute` only for `createPartitions`, `deletePartitions` and `store`) but otherwise
  ignores them: those with `distribute: true` are not copied to delta events.
- The kinds of additional infos still marked `#TODO#` in the specification are not used: the
  existing message kinds (`IdNotFound`, `DepthLimitIncorrect`, ...) are reported as before.

## Error events outside of a participation have sequence number 0

Decided in [#473](https://github.com/LionWeb-io/lionweb-jvm/issues/473).

The [delta specification](https://lionweb.io/specification/2026.1/delta/delta-api.html#event-sequence-number)
says that every event has a sequence number, a positive integer unique per participation, starting
at 1.

The repository side of LionWeb JVM (`InMemoryServer` and the server module) sometimes has to
answer with an `ErrorEvent` a message received on a connection which is not bound to any active
participation: a command sent before signing on, after signing off, or after the participation
was resumed on another connection, and a message of unknown kind without a query id. Such events
have sequence number 0.

### Why

There is no participation to which the event could be attributed, so there is no sequence to take
a number from. Using the numbers of a participation which is not bound to the connection would
create gaps in that participation's sequence. The value 0 cannot be confused with the number of
an event belonging to a participation.
