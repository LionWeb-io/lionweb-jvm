# Changelog

### Version 1.6.3

* **Breaking change**: Java 17 is the minimum supported version for all the published libraries, which targeted Java 11 before (the Gradle plugin already required Java 17). Users on Java 11 must move to Java 17 or later, or stay on version 1.6.2 (issue #638)

### Version 1.6.2

* Fix `DynamicClassifierInstance.setReferenceValues` (so `DynamicNode` and `DynamicAnnotationInstance`): on a node of an observed partition it no longer throws a `NullPointerException` when the reference had no values; the removals of the previous values are notified from the last to the first, so that each index is the one the value has when it is removed; the list received is copied, so it can be immutable and later changes to it do not change the node (issue #604)
* Fix `BaseAnnotation` (Kotlin): `getAnnotationDefinition()` returned `null`; it now returns the annotation registered for the class, as `getClassifier()` did
* Fix `EMFMetamodelImporter`: the LionCore builtins language is recognized by the value of its key, not by the identity of the string, so it is no longer added as a dependency of an imported language when its key is an equal but distinct string
* Fix `DynamicClassifierInstance`: a boolean property set to a `Boolean` `false` that is not the cached `Boolean.FALSE` instance is now treated as `false`
* Fix the reading of LionWeb data on platforms whose default charset is not UTF-8 (such as Windows before JDK 18): `DeltaMessageSerialization.deserialize(File)` and `JSONResourceFactory` (EMF) read UTF-8. New constant `JsonSerialization.LIONWEB_CHARSET` (UTF-8, as JSON requires), used wherever the library encodes or decodes LionWeb data
* Fix `EMFMetamodelImporter` in a Turkish locale: the container concept of a multi-valued attribute named, for example, `items` got a different name, ID and key (`İtems`); letter case is now changed with `Locale.ROOT`
* **Breaking change** (source only, binary compatible): the language classes no longer use raw types. `M3Node`, `LanguageEntity`, `Classifier`, `DataType`, `Feature` and `Link` are declared with `<T extends M3Node<T>>`, so a subclass must pass its own type (`class MyClassifier extends Classifier<MyClassifier>`). `Language.getElements()`, `Classifier.getFeatureByName()`, `Classifier.getLinkByName()` and `Link.getType()` return `List<LanguageEntity<?>>`, `Feature<?>`, `Link<?>` and `Classifier<?>`
* **Breaking change**: `ErrorEventReceivedException` no longer defines `equals` and `hashCode`, so two instances are equal only if they are the same object, as for any exception; compare `getCode()` and `getErrorMessage()` instead
* **Breaking change** (source only): `ExtendedLionWebClient.Builder` is a static nested class, created with `new ExtendedLionWebClient.Builder()`, like `LionWebBulkClient.Builder`; `client.new Builder()` no longer compiles
* `BulkRequestFailureException` no longer overrides `toString()`, which printed a wrong class name (`RequestFailureException{...}`); the default one prints the class name and the message, which has the URL, the response code and the body
* `JSONResourceFactory` (EMF) keeps a trailing empty segment when splitting a reference or a path that ends with the separator (`split(regex, -1)`); well-formed references are not affected
* Build: compiler warnings fail the build, for javac (`-Xlint:all` except `serial`) and Kotlin, and Error Prone runs on the Java code when building on JDK 21 or later (`-PwarningsAsErrors=false` lists all the warnings without failing). The existing warnings are fixed, or suppressed on the narrowest scope with a reason
* Bump dependencies: protobuf 4.37.0, Kotlin 2.5.0, Gradle 9.9.4, dokka 2.3.1, ktlint Gradle plugin 15.0.1, CPD Gradle plugin 4.0

### Version 1.6.1

* JSON formatting options now reach the places where the library writes JSON itself (issue #590, follow-up of #316):
  * New `LineSeparator` enum (`LF`, `CRLF`, `SYSTEM`) and immutable `JsonFormatting` (line separator and `IndentationStyle`, `JsonFormatting.DEFAULT` being LF and two spaces). `JsonSerialization` and `LowLevelJsonSerialization` gain `getLineSeparator`/`setLineSeparator` and `getFormatting`/`setFormatting`. **Breaking change**: `setOsDependentEol(boolean)` and `isOsDependentEol()`, added in 1.6.0, are removed: use `setLineSeparator(LineSeparator.SYSTEM)` (or `LF`, or `CRLF`, which can now be forced on any OS) and `getLineSeparator()`
  * `JsonSerialization.saveLanguageToFile` gains overloads taking a `JsonFormatting`; the existing ones still write LF and two spaces
  * `RepoSerialization` gains `setFormatting`/`getFormatting`: when set, the JSON files written by `downloadRepoAsDirectory` and `downloadRepoAsZip` are reformatted; by default the JSON received from the repository is written unchanged
  * `emf-cli`: `import-metamodel` and `import-model` accept `--line-separator` (`lf`, `crlf`, `system`) and `--indentation` (`2`, `4`); defaults are unchanged
* Fix a memory leak: `SerializedPropertyValue.get` interned every property value shorter than 128 characters in a static map which was never evicted, so long-running processes (e.g., the in-memory delta and bulk repositories) retained every value ever read or written. Values are now shared through a fixed-size, lossy cache (16384 entries), which keeps allocations low when deserializing models with repeated values while bounding memory (issue #599)

### Version 1.6.0

* Support for LionWeb 2026.1 (umbrella issue #450): `LionWebVersion.v2026_1` (see also 1.5.2), the 2026.1 serialization rules, the Delta protocol 2026.1 (participations, sequence numbers, all queries, commands and events, error codes and command validation, `NoOp` and additional infos) and the 2026.1 bulk API (command ids, additional infos, `depthLimit` of `listPartitions`). `LionWebVersion.currentVersion` remains 2024.1. The 2026.1 deviations we chose to keep are listed in `SPEC_DEVIATIONS.md`. Breaking changes are marked as such below
* Bulk API 2026.1: command ids, additional infos and the depth limit of `listPartitions` (issue #470). The client stays compatible with 2024.1 repositories, such as the current lionweb-repository:
  * Every bulk command (`ids`, `listPartitions`, `createPartitions`, `deletePartitions`, `store`, `retrieve`) sent by the HTTP client carries a `commandId` query parameter. Ids are generated cheaply (the client id, a random part chosen once per client and a counter) unless given by the caller through the new `BulkCommandOptions` (package `io.lionweb.client.api`), accepted by new overloads of `LionWebBulkClient` (`store`, `createPartitions`, `deletePartitions`, `listPartitions`, `retrieve`, `ids`, `storeChunk`, `createPartitionsFromChunk`, `listPartitionsAsChunk`, `rawStore`, `rawCreatePartitions`) and of the `ClientFor*` classes
  * `BulkCommandOptions` also carries the additional infos of the request, sent as a JSON array in the `additionalInfos` query parameter, so that the body of `store` and `createPartitions` is still the chunk itself and can be streamed. `ResponseMessage` represents additional infos too: it gains the optional `distribute` flag (`isDistribute()`, new constructor) and `toJson()`. Additional infos to distribute are rejected by the client for `listPartitions`, `retrieve` and `ids`, as in the specification
  * Responses are read from `additionalInfos` and, when absent, from `messages`, in `ResponseMessage.fromResponse`, `BulkRequestFailureException.getMessages()`, the `ResponseMessagesListener` (also for streamed retrieves) and when reading the `RepoVersion`. Responses with neither, or with malformed messages, no longer fail
  * New `listPartitions(int depthLimit)` on `BulkAPIClient` and `LionWebBulkClient`, returning the partitions with their descendants up to the given depth reachable from them, and `listPartitionsAsChunk(int depthLimit)` on `ChunkLevelBulkAPIClient`, returning all the nodes. The existing `listPartitions()`, `listPartitionsIDs()` and `listPartitionsWithVersion()` now send `depthLimit=0` explicitly and keep returning only the partitions. Default implementations in the interfaces (used by the in-memory clients) list the partitions and then retrieve them
* HTTP bulk server: 2026.1 bulk API (issue #470):
  * **Breaking change**: `listPartitions` honours `depthLimit` and, as in the 2026.1 specification, returns the partitions with all their descendants when `depthLimit` is omitted (it returned only the partitions before). Invalid values are reported with `DepthLimitIncorrect`. Clients of version 1.5.x or earlier, which do not send `depthLimit`, receive the descendants too, but their `listPartitions()` and `listPartitionsIDs()` results are not affected. Other clients should send `depthLimit=0` to list only the partitions
  * The messages of responses are reported under both `additionalInfos` (2026.1) and `messages` (2024.1, read by clients of version 1.5.x or earlier). `RepoVersion` stays the last message
  * The `commandId` query parameter is accepted (not required) and echoed in the `commandId` member of the response; the `additionalInfos` query parameter is validated, but otherwise ignored. See `SPEC_DEVIATIONS.md`
* Kotlin client: `createPartition` accepts partitions with children, as allowed by the 2026.1 specification (issue #470)
* Gradle plugin: `generateLWNodeClasses` generates a class for each annotation, as it does for concepts: typed accessors for its properties, containments and references (including the features of the implemented interfaces) and the reflective API implemented with direct field access, without reflection or maps. Annotation classes extend the class of the extended annotation, or the new `AbstractAnnotationInstance`; `getAnnotated()` is typed with the annotated concept. The generated `<Language>Serialization` registers the annotation classes, so annotation instances are deserialized into them instead of `DynamicAnnotationInstance`. The annotation classes implement `INamed`, but not the Java interfaces generated for other LionWeb interfaces, which extend `Node` (issue #577)
* `AnnotationInstance.setAnnotated(ClassifierInstance)` (a default method doing nothing): `AbstractClassifierInstance.addAnnotation` and `removeAnnotation` call it on any annotation instance, rather than only on `DynamicAnnotationInstance`, so that other implementations can keep track of the annotated node. New `AbstractAnnotationInstance`, a base class for statically-typed annotation instances holding the ID and the annotated node. Annotation instances attached to a node of an observed partition now notify the observer of their changes, also when the observer is registered after they are attached, and moving a `DynamicAnnotationInstance` away from a node which is not a `DynamicNode` removes it from that node (issue #577)
* Fix `SerializedJsonComparisonUtils`, which failed comparing nodes with annotations (issue #577)
* Delta protocol, repository side: participations, sequence numbers and event routing follow the LionWeb Delta protocol 2026.1 (issue #473 and the server part of #471):
  * The participation is bound to the connection: each `DeltaChannel` monitored by `InMemoryServer.monitorDeltaChannel` is one connection, bound to a participation by `SignOnRequest` and `ReconnectRequest`. Commands and subscriptions received through a channel are attributed to its participation; a command whose participation id is not the one bound to the channel is rejected with `invalidParticipation`. Several participations no longer share the state of a channel (before, the last one signing on through a channel took it over, and SignOff ended the wrong one)
  * Each participation has its own event sequence numbers, starting at 1 and without gaps, assigned when the event is sent, in the order in which the commands are applied (before, each channel had one counter shared by all participations)
  * The participation which sent a command always receives the events it causes, even if not subscribed to the partition; the other participations receive only the events of the partitions they are subscribed to, each event at most once
  * `ListAndSubscribePartitionsRequest` returns the full content of all the partitions and subscribes to them (before, it returned only the partition nodes and did not subscribe to their contents)
  * `SignOnRequest` and `ReconnectRequest` are answered with `unsupportedProtocolVersion` for unknown protocol versions and with `unknownRepository` for a repository other than the one of the channel; `ReconnectRequest` is answered with `invalidParticipation` if the client id or the protocol version are not those of the SignOn. A reconnected participation keeps its subscriptions and its sequence numbers, and it is moved to the new connection; events are not sent nor numbered while a participation is disconnected, and `ReconnectResponse.lastSentSequenceNumber` is the number of the last event sent to it. `ErrorResponse`s sent by the repository always have an error code
  * New `InMemoryServer.unmonitorDeltaChannel(channel)` (the participation stays active, to be resumed with a Reconnect), `getParticipationId(channel)`, `getClientId(channel)` and `sendErrorEvent(channel, errorCode, message)`. New `DeltaChannel.sendEvent(participationId, event)`, through which the repository sends events already numbered for the participation. **Breaking change**: `DeltaChannel.sendEvent(participationId, Function)` and `supportsTargetedEvents()`, added in 1.4.6 and no longer used by `InMemoryServer`, are removed. New default `DeltaCommandReceiver.receiveCommand(command)`, for commands received from the participation bound to the connection. New `StandardErrorCode` values `MESSAGE_SYNTAX_INCORRECT`, `UNSUPPORTED_PROTOCOL_VERSION` and `UNKNOWN_REPOSITORY`
  * **Breaking change** (wire format of the server module): `WebSocketDeltaServer` and `WebSocketDeltaChannel` no longer add the non-standard `participationId` member to commands, as the participation is bound to the WebSocket connection. `WebSocketDeltaServer` connects each WebSocket connection to the `InMemoryServer` as its own channel, delegating subscriptions, sequence numbers and routing to it (its own subscription tracking, its global event counter and its public `broadcastChannel` are removed). Messages of unknown kinds, or which cannot be read, are answered with a `messageKindUnknown` or `messageSyntaxIncorrect` error (an `ErrorResponse` if the message has a query id, an `ErrorEvent` otherwise) instead of being silently dropped
  * `DeltaClient` processes events with sequence number 0, which the repository sends outside of any participation (e.g. the `ErrorEvent` answering a command sent after sign-off), immediately, instead of discarding them as duplicates
* Delta protocol: the missing queries, commands and events of the LionWeb Delta protocol 2026.1 (issue #474):
  * New message classes `ContinuedCommand`, `ContinuedEvent` and `ContinuedQueryResponse`, registered in `DeltaMessageSerialization` and covered by the schema test. Split messages are supported on the receiving side only: LionWeb JVM never splits the messages it sends. The in-memory repository reassembles split commands (`AddPartition`, `AddChild`, `ReplaceChild`, `AddAnnotation`, `ReplaceAnnotation` with `split` true) from their `ContinuedCommand`s and executes them once complete; another message received in the meantime discards the split command with an `interruptedContinuedChunk` error, and invalid continued chunks are answered with `noActiveSplitMessage`, `duplicateContinuedChunk`, `unknownSplittableMessageInContinuedChunk` or `invalidSplittableMessageInContinuedChunk`. `DeltaClient` reassembles split events from their `ContinuedEvent`s, in order of sequence number, reporting problems to the new default method `DeltaEventSequenceListener.splitEventNotReassembled`. `WebSocketDeltaChannel` reassembles split query responses before handing them over; the reassembly is available to other channels through the new classes `SplitQueryResponses` and `SplitMessageAssembly`
  * Custom messages: new classes `CustomCommand`, `CustomEvent`, `CustomQuery` and `CustomQueryResponse` (interface `CustomMessage`), keeping the members specific to the message kind as a `JsonObject`. `DeltaMessageSerialization` reads messages whose kind starts with `Custom_` as custom messages (custom responses, which cannot be told apart from custom queries, are read as `CustomQuery`: `CustomQuery.toResponse()` converts them). **Breaking change**: `DeltaMessageSerialization.deserialize` returns such objects instead of null for `Custom_*` kinds. The in-memory repository answers custom queries and commands with `messageKindUnknown` (before, any unsupported query or command got `Custom_notImplemented`); `WebSocketDeltaServer` hands custom messages over to it, so that the error event of a custom command is attributed to it. `DeltaClient` gains `sendCustomQuery`, `sendCustomCommand` and the hook `onCustomEvent`: custom events are ignored by default, but their sequence numbers are taken into account (before, they were dropped by `WebSocketDeltaChannel`, leaving a gap in the sequence)
  * `CompositeCommand` is implemented by the in-memory repository: the parts (also nested composite commands) are applied in order, atomically (see SPEC_DEVIATIONS.md), using an undo log of `RepositoryData` which is active only while a composite command is applied. Each participation receives one `CompositeEvent` with the parts concerning the partitions it is subscribed to (all of them for the sender), numbered after the composite event; no participation receives an empty composite event. A composite command containing split or continued commands is rejected with `compositeCommandContainsSplittable`. New `DeltaClient.sendCompositeCommand`
  * `SubscribeToChangingPartitions` and `InformAboutChangingPartitions` are implemented by the in-memory repository (before, they were answered with `Custom_notImplemented`): `PartitionAdded` is sent to the participations following the creation of partitions (subscribing them to the new partitions with `SubscribeToChangingPartitions`, or sending the new partitions up to the requested depth with `InformAboutChangingPartitions`), `PartitionDeleted` to the ones following the deletion and to the ones subscribed to the deleted partition. Later requests replace the previous ones; mixing the two queries is rejected with `mixedInformAboutAndSubscribeToChangingPartitions`. **Breaking change**: `ListAndSubscribePartitions` subscribes only to the existing partitions, as the specification says: it no longer makes the participation receive the creation and deletion of partitions (a stopgap added in 1.6.0 development). New `DeltaClient.sendSubscribeToChangingPartitionsRequest`, `sendInformAboutChangingPartitionsRequest` and the hooks `onPartitionAdded` and `onPartitionDeleted`; new `InformAboutChangingPartitionsRequest(queryId, creation, deletion, depthLimit)` constructor
  * `GetAvailableIds` is implemented by the in-memory repository: it returns ids which are not used in the repository and which have never been handed out before (at most 10,000 per request, as the specification allows returning fewer), and requires a participation. `RepositoryData.ids`, shared with the bulk API, is now synchronized. New `DeltaClient.sendGetAvailableIdsRequest`
  * `ListPartitions` honours `depthLimit` (before, only the partition nodes were returned); a negative depth limit is answered with `invalidDepthLimit`. New `DeltaClient.sendListPartitionsRequest(depthLimit)`
  * New `DeltaClient` methods for the MoveAndReplace commands, already implemented by the in-memory repository: `sendMoveAndReplaceChildFromContainmentInOtherParentCommand`, `sendMoveAndReplaceChildFromOtherContainmentInSameParentCommand`, `sendMoveAndReplaceChildInSameContainmentInSameParentCommand`, `sendMoveAndReplaceAnnotationFromOtherParentCommand` and `sendMoveAndReplaceAnnotationInSameParentCommand`
  * New `StandardErrorCode` values `MIXED_INFORM_ABOUT_AND_SUBSCRIBE_TO_CHANGING_PARTITIONS`, `INVALID_DEPTH_LIMIT`, `NO_ACTIVE_SPLIT_MESSAGE`, `DUPLICATE_CONTINUED_CHUNK`, `UNKNOWN_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK`, `INVALID_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK`, `INTERRUPTED_CONTINUED_CHUNK` and `COMPOSITE_COMMAND_CONTAINS_SPLITTABLE`
* Delta protocol: error codes, command validation, `NoOp` and additional infos (issue #475):
  * **Breaking change**: `StandardErrorCode` contains exactly the error codes of section 5.4 of the 2026.1 specification. The non-standard `UNKNOWN_INDEX` (`unknownIndex`), `INDEX_NODE_MISMATCH` (`indexNodeMismatch`), `MOVE_WITHOUT_PARENT` (`moveWithoutParent`) and `INVALID_MOVE` (`invalidMove`), which were never sent, are removed: use `INDEX_OUT_OF_RANGE`, `INDEX_CHILD_MISMATCH`/`INDEX_ANNOTATION_MISMATCH`, `PARENT_MISMATCH` and `CIRCULAR_CONTAINMENT`/`OLD_AND_NEW_PARENT_IDENTICAL` respectively. New values `MISSING_REQUIRED_MESSAGE_PARAMETER`, `INVALID_ANCHOR_NODE`, `DUPLICATE_NODE_ID`, `PARENT_CONTAINMENT_MISMATCH`, `UNKNOWN_REFERENCE`, `REFERENCE_ALREADY_SET`, `REFERENCE_NOT_SET`, `INDEX_REFERENCE_MISMATCH`, `UNKNOWN_PROPERTY`, `PROPERTY_ALREADY_SET`, `PROPERTY_NOT_SET`, `ALREADY_SUBSCRIBED_TO_PARTITION` and `NOT_SUBSCRIBED_TO_PARTITION`, and `StandardErrorCode.fromCode(String)`
  * The in-memory repository checks all the structural preconditions of the delta commands before changing anything, and answers a rejected command with an `ErrorEvent` carrying its `originCommands`, sent only to the sender. Language-dependent checks are not done (see SPEC_DEVIATIONS.md). Newly checked: the existence of every node a command mentions (e.g. `movedChild`, `deletedChild`, `replacedAnnotation`) and that it is a child or annotation of the given parent (`parentMismatch`); `propertyAlreadySet` for `AddProperty`, `propertyNotSet` for `ChangeProperty` and `DeleteProperty`; `referenceNotSet`, `indexReferenceMismatch` (the old/deleted target and resolve info must match the stored entry) and `undefinedReferenceTarget` for the reference commands. The details of an error are sent as an additional info of the `ErrorEvent`, whose kind is the error code (e.g. `node` and `parameter` for `unknownNode`)
  * **Breaking change** (behaviour of the in-memory repository): `MoveChildInSameContainmentInSameParent` and `MoveAnnotationInSameParent` with `indexOffset` 0 are rejected with `invalidIndexOffset`, as the specification says (before, they were applied as moves changing nothing). `ChangeProperty`/`DeleteProperty` on an unset property, `AddProperty` on a set property and `ChangeReference`/`DeleteReference` whose old target does not match are rejected (before, they were applied). The `ErrorEvent` for an unknown node is attributed to the command (before, it had no `originCommands`) and its message changed. Errors in the chunk of a new node are reported with the specific chunk error codes: `invalidAnchorNode` (before `Custom_invalidTree` or `parentMismatch`), `duplicateNodeId` (before `nodeAlreadyExists`), `parentContainmentMismatch` (before `parentMismatch`)
  * The in-memory repository answers commands which change nothing with a `NoOp` event, sent only to the sender, so that it receives an event for each of its commands and the sequence numbers stay consistent: `ChangeProperty` to the current value, `ChangeReference` to the current target and resolve info, `ChangeClassifier` to the current classifier and a `CompositeCommand` causing no event (e.g. without parts). Within a composite command, the `NoOp` of a part is a part of the `CompositeEvent` of the sender only. The repository version is not increased by a `NoOp`. `DeltaClient` already accepted `NoOp` events
  * Additional infos: the in-memory repository copies the additional infos of a command with `distribute` true to all the events resulting from it, as received by all the participations (also to `NoOp` and `ErrorEvent`; the infos of a composite command go to the `CompositeEvent`, the ones of its parts to the corresponding parts), without the `distribute` flag, which is valid only in commands. New `DeltaClient.withCommandAdditionalInfos(infos, action)`, attaching additional infos to the commands sent while running the action (both those of the `send...Command` methods and those describing local changes), and the hook `DeltaClient.onAdditionalInfos(event)`, invoked for each event received with additional infos. Additional infos of bulk commands are not yet distributed to the delta events: this will follow the bulk API changes of issue #470

### Version 1.5.2

* Fix four bugs of `DeltaClient` (issues #489, #490, #491, #492):
  * `AddChild`, `AddPartition` and `ReplaceChild` commands are now sent with the descendants of the added node, instead of the node alone
  * Property values are converted with the primitive values serialization of the client's serialization, so that `Integer`, enumeration and other non-String values are correctly sent and applied when received. Values received are deserialized using the type of the property
  * Nodes (and their descendants, including annotations) added by the client itself, or received through `ChildAdded` and `ChildReplaced`, are now monitored, so events concerning them are applied; nodes removed by the client are no longer monitored. A cleared weak reference no longer stops the processing of the other nodes with the same id
  * Query methods (`sendListPartitionsRequest`, `sendListAndSubscribePartitionsRequest`, `sendSubscribeToPartitionContentsRequest`, `sendUnsubscribeFromPartitionContentsRequest`) throw an `ErrorEventReceivedException` with the code and message received when the repository answers with an `ErrorResponse`, instead of a `ClassCastException`
* Delta protocol: the message classes match the LionWeb Delta protocol 2026.1 (issues #472, #428, #493 and the message/client part of #471):
  * **Breaking change**: message classes renamed to the 2026.1 message kinds (the class name is the wire `messageKind`): `MoveChildInSameContainment` → `MoveChildInSameContainmentInSameParent`, `MoveChildFromOtherContainment` → `MoveChildFromContainmentInOtherParent`, `ChildMovedInSameContainment` → `ChildMovedInSameContainmentInSameParent`, `ChildMovedFromOtherContainment` → `ChildMovedFromContainmentInOtherParent`. The `DeltaClient` methods are renamed accordingly: `sendMoveChildInSameContainmentCommand` → `sendMoveChildInSameContainmentInSameParentCommand`, `sendMoveChildFromOtherContainmentCommand` → `sendMoveChildFromContainmentInOtherParentCommand`
  * **Breaking change**: the 24 reference target/resolveInfo/entry move classes, which do not exist in 2026.1 and were neither registered nor handled, are removed: `AddReferenceTarget`, `ChangeReferenceTarget`, `DeleteReferenceTarget`, `AddReferenceResolveInfo`, `ChangeReferenceResolveInfo`, `DeleteReferenceResolveInfo`, `MoveEntryInSameReference`, `MoveEntryFromOtherReference`, `MoveEntryFromOtherReferenceInSameParent`, `MoveAndReplaceEntryInSameReference`, `MoveAndReplaceEntryFromOtherReference`, `MoveAndReplaceEntryFromOtherReferenceInSameParent` and the corresponding events (`ReferenceTargetAdded`, `ReferenceTargetChanged`, `ReferenceTargetDeleted`, `ReferenceResolveInfoAdded`, `ReferenceResolveInfoChanged`, `ReferenceResolveInfoDeleted`, `EntryMovedInSameReference`, `EntryMovedFromOtherReference`, `EntryMovedFromOtherReferenceInSameParent`, `EntryMovedAndReplacedInSameReference`, `EntryMovedAndReplacedFromOtherReference`, `EntryMovedAndReplacedFromOtherReferenceInSameParent`). Use `AddReference`, `ChangeReference` and `DeleteReference`
  * **Breaking change**: `DeltaProtocolVersion.v2025_1` is removed; `v2026_1` is the only version, and `DeltaClient` now sends it. New `DeltaProtocolVersion.lookupWireString(String)` returns null for unknown versions; when deserializing, an unknown `deltaProtocolVersion` is read as null instead of failing the whole message, so that the repository can answer `unsupportedProtocolVersion`. `fromWireString` throws an `IllegalArgumentException` for unknown versions
  * **Breaking change**: the `DeltaClient` constructors require the id of the repository: `DeltaClient(channel, clientId, repositoryId)` and `DeltaClient(lionWebVersion, channel, clientId, repositoryId)`. The client sends it in `SignOnRequest` and, together with the protocol version and the client id, in `ReconnectRequest`. New getters `getClientId()`, `getRepositoryId()` and `getDeltaProtocolVersion()`
  * **Breaking change**: `SignOnRequest` and `ReconnectRequest` are final and their fields are final; their constructors require all the members required by the protocol: `SignOnRequest(queryId, deltaProtocolVersion, clientId, repositoryId)` and `ReconnectRequest(queryId, deltaProtocolVersion, clientId, repositoryId, participationId, lastReceivedSequenceNumber)`
  * **Breaking change**: `split` is removed from `DeltaCommand` and `BaseDeltaEvent` (including the `DeltaCommand(commandId, split)` constructor) and is only on the messages the protocol allows to be split, which implement the new `SplittableMessage` interface: `AddPartition`, `AddChild`, `ReplaceChild`, `AddAnnotation`, `ReplaceAnnotation`, `PartitionAdded`, `ChildAdded`, `ChildReplaced`, `AnnotationAdded`, `AnnotationReplaced`, `ListPartitionsResponse`, `ListAndSubscribePartitionsResponse` and `SubscribeToPartitionContentsResponse`. `split` is only written when true. `ListPartitionsResponse.split` is now a `boolean`
  * Serialization never writes `null` for a top-level member of a message: optional members (e.g. `newReference` and `newResolveInfo` of the reference commands and events) are omitted when null. Nulls allowed inside nodes (`parent`, property values, reference targets) are still written. `AdditionalInfo.data` is always written. `ErrorEvent.message` and `ErrorResponse.message` are never null (a null message becomes an empty string)
  * New `SubscribeToChangingPartitionsRequest.isCreation()` and `isDeletion()`, `GetAvailableIdsResponse.getIds()`, `ListPartitionsRequest(queryId, depthLimit)` and `DeltaMessageSerialization.getKnownKinds()`
  * The serialized messages are validated in tests against the 2026.1 delta JSON schema, and the delta fixtures of lionweb-integration-testing (now pinned to a commit) are all expected to be supported, except split (`Continued*`) and custom (`Custom_*`) messages, which are not supported yet
  * The server `demo-client` command and the integration test client accept a `--repository-id` option (default `repo`)
* `DeltaClient` handles all the delta events and tracks sequence numbers (issue #476):
  * All events are applied: annotation moves (`AnnotationMovedInSameParent`, `AnnotationMovedFromOtherParent`), moves replacing a node (`ChildMovedAndReplaced*`, `AnnotationMovedAndReplaced*`), `CompositeEvent` (parts processed in order, without transactional semantics), `NoOp` and `ClassifierChanged`. Unknown query responses are ignored instead of throwing `UnsupportedOperationException`
  * Events caused by the client's own commands are no longer all dropped. Events whose origin commands were all produced by observing local changes (hence already applied) are ignored; events of commands sent through the explicit `send...Command` methods, which do not change the local nodes, are applied when they arrive; events with mixed origin (e.g. resulting from conflict resolution) are applied. `ErrorEvent`s are always delivered to the new overridable `onErrorEvent(ErrorEvent)` (by default it throws `ErrorEventReceivedException`, as before)
  * Events are applied in order of `sequenceNumber`: events received ahead of time are buffered (the buffer is allocated only when needed) until the missing ones arrive, up to `setMaxBufferedEvents(int)` events (default 128); then the missing events are considered lost. `skipMissingEvents()` stops waiting explicitly. Out-of-order, missed and duplicate events are reported to the new `DeltaEventSequenceListener` (`setEventSequenceListener`). The parts of a composite event are counted in the sequence. `getLastSequenceNumber()` returns the last sequence number processed, reset on sign-on; the new `sendReconnectRequest(participationId)` uses it
  * `ClassifierChanged` changes in place the concept of `DynamicNode`s and the annotation of `DynamicAnnotationInstance`s, keeping their identity and feature values; for other instances (e.g. generated classes) the overridable `onClassifierChangedForTypedInstance` is invoked, which throws `UnsupportedOperationException` by default
  * `AnnotationAdded` respects the `index`; `ReferenceAdded` and `ReferenceChanged` accept a null `newReference` with a `newResolveInfo`
  * Nodes removed by `ChildDeleted`, `ChildReplaced`, `AnnotationDeleted`, `AnnotationReplaced` and by the replacing moves are no longer monitored; annotations of a monitored partition are monitored
  * Setting a property to null (through the observed nodes or `sendSetPropertyCommand`) sends `DeleteProperty`, instead of `AddProperty`/`ChangeProperty` with a null value
* New `ClassifierInstance.addAnnotation(int index, AnnotationInstance)`, inserting an annotation at a given position; the default implementation supports only appending, `AbstractClassifierInstance` supports any position
* Functional tests run against the most recent lionweb-server (commit `49c2208` of `develop`, September 2026, instead of `b69b72c`, September 2025), which also accepts LionWeb 2026.1 repositories. The Docker image used by `client-testing` (`AbstractClientFunctionalTest`) now uses Node.js 24, as required by lionweb-server, and starts the server with `node dist/bin/lionweb-server.js --config server-config.json`, which creates the database and the repositories and then starts listening (the `dev-setup` and `dev-run` scripts no longer exist). Projects building their own image from `clienttesting-lionweb-server-Dockerfile` with an older `lionwebServerCommitID` need the previous Dockerfile (issue #580)
* Functional tests also run against lionweb-server with LionWeb 2026.1 repositories: the bulk API tests of the Java client and the tests of the Kotlin client, plus tests of the 2026.1 bulk API features (issue #580)
* Server module: `lionweb-server` and `demo-client` accept `--lionweb-version` (e.g. `2023.1`, `2024.1`), defaulting to `LionWebVersion.currentVersion`, instead of always using 2024.1 (issue #580)
* Support LionWeb 2026.1 (issue #468):
  * New `LionWebVersion.v2026_1`. LionCore and LionCore builtins for 2026.1 use the `-2026-1` id suffix and match the reference models of the specification exactly (the `-id-Classifier-features`, `-id-Language-dependsOn` and `-id-IKeyed-key` ids, listed as known issues in 2024.1, are correct in 2026.1). `LionWebVersion.currentVersion` remains 2024.1, and so do the published artifact ids
  * New `LionWebVersion.isAtLeast(LionWebVersion)`, an ordinal comparison now used by all version-specific code instead of identity checks against a single version. In particular, with 2026.1 references to LionCore and builtins elements are serialized without target id and with the qualified resolveInfo, as for 2024.1 (specification section 3.4)
  * Fix the deserialization of languages with structured data types when the version of the serialization differs from `currentVersion`: the `StructuredDataType` and `Field` instantiators used the `currentVersion` metamodel. New `StructuredDataType(LionWebVersion[, id])` and `Field(LionWebVersion[, id])` constructors
  * Gradle plugin: the generated code refers to LionCore and builtins of any LionWeb version, and the dependency added to the compilation is derived from the specification version the plugin is built for, instead of being hardcoded to `lionweb-2024.1-core`
* Fix `DynamicClassifierInstance.addChild(Containment, Node, int)` reporting the wrong index to partition observers: it reported the last position instead of the position the child was inserted at, so `DeltaClient` sent `AddChild` with the wrong index (issue #488)
* The EOL and indentation style of the exported JSON is now configurable — mainly to be able to avoid problems with OS in combination with Git.
  Use `setOsDependentEol(true)` and/or `setIndentationStyle(IndentationStyle.FourSpaces)` on `JsonSerialization` or `LowLevelJsonSerialization`.
  (By default, Gson's standard pretty printing is used, as before.)

* Serialization rules new in 2026.1 (issue #469), applied whatever the `LionWebVersion`:
  * `ChunkValidator` reports reference targets with neither `reference` nor `resolveInfo`, forbidden by section 4.4.4. The reader still accepts them and the serializer still writes them as they are, as well as `parent: null` on non-root nodes (see `SPEC_DEVIATIONS.md`); `ChunkValidator` reports a node listed as child or annotation of another node but with `parent: null`, without failing
  * `ClassifierResolver` does not resolve abstract concepts, so a node cannot be an instance of one (section 4.4): deserialization throws an `UnresolvedClassifierException` saying the concept is abstract. The check has no cost per node: abstract concepts are kept in a separate map consulted only when a resolution fails
  * The examples of section 5 of the specification are test fixtures, and a test documents that `reference` takes precedence over `resolveInfo`

### Version 1.5.1

* Streaming of serialization chunks (issue #218):
  * New `SerializationChunkReader` (core) reads a chunk incrementally from a `Reader`/`InputStream` with Gson's `JsonReader`, without building the JSON tree, returning the nodes one at a time as an `Iterator` or as a `Stream` (to be closed if not fully consumed), or the whole `SerializationChunk` with `readChunk()`. The members of the chunk can be in any order: when `languages` follows `nodes`, the languages are available once the nodes have been read. `SerializationChunkReader.inside(JsonReader)` reads a chunk embedded in a larger document, such as a repository response
  * New `SerializationChunkWriter` (core) writes a chunk one node at a time to a `Writer`/`OutputStream`; it writes `languages` after `nodes`, declaring the languages used by the nodes written
  * New `LowLevelJsonSerialization.deserializeSerializationBlock(Reader)` and `deserializeSerializationBlock(InputStream)`. `deserializeSerializationBlock(String)` and `deserializeSerializationBlock(File)`, as well as `JsonSerialization.deserializeToNodes(String)`, `deserializeToNodes(InputStream)` and `deserializeToNodes(File)`, now use the streaming reader: on LargeLanguage.json reading a chunk is about 16% faster and allocates about half the memory. Malformed JSON is now reported by these methods as a `DeserializationException` rather than a Gson `JsonSyntaxException`
  * The HTTP chunk level client (`ClientForChunkLevelBulkAPIs`, `LionWebBulkClient`) now streams: `retrieveAsStreamChunk` returns the nodes while they are read from the HTTP response (close the stream if it is not consumed completely), `storeChunk(Stream)` writes the nodes to the gzip-compressed request while it is sent (chunked transfer encoding) without collecting them first, and `retrieveAsChunk` and `storeChunk(List)` use the same paths instead of going through strings and JSON trees
  * The HTTP bulk server reads the chunks of `store` and `createPartitions` while they are received
* `ChunkValidator` and `PartitionChunkValidator` can validate a chunk one node at a time: `startValidation()` returns a `ChunkValidator.Session` that takes the serialization format version, the languages and the nodes in any order, and `finish()` returns the `ValidationResult`. The session does not retain the nodes: it keeps only their IDs, the IDs of their parents and where each node is listed as child or annotation, so a chunk can be validated while it is read without holding it all in memory. The issues reported are the same ones `validate(SerializationChunk)` reports, which now uses a session too and is faster, allocating about a third less. `./gradlew :core:jmhBenchmark` accepts `-PjmhArgs`, e.g. `-PjmhArgs="ChunkValidatorBenchmark -prof gc"` (issue #257)
* **Breaking change** for subclasses of `ChunkValidator` or `PartitionChunkValidator` overriding the protected hook `additionalChecks(SerializationChunk, Map<String, SerializedClassifierInstance>, ValidationResult)`: the hook is removed, and is replaced by `additionalChecks(ChunkValidator.Session, ValidationResult)`, invoked by both `validate(SerializationChunk)` and `Session.finish()`. Code only calling `validate` or `isValid` is not affected. To migrate, override the new hook and use the session's `containsNode(id)`, `getContainedNodeIDs()` (IDs listed as children or annotations) and `getRootIDs()` instead of the chunk and the map of nodes; checks that need other data of the nodes should be done by overriding `validate(SerializationChunk)` and adding issues to the result returned by `super.validate(chunk)`. Subclasses of `PartitionChunkValidator` call `super.additionalChecks(session, result)` to keep its checks (issue #257)
* Fix stale results of `Classifier.allFeatures()`, `allProperties()`, `allContainments()`, `allReferences()` and `allLinks()` when the inheritance hierarchy or the features of an ancestor change after they have been computed (e.g. setting the extended concept, implementing or extending an interface, setting the extended annotation, adding or removing a feature of an ancestor, including through the reflective `Node` API). The caches are now validated against a global counter of M3 modifications, so a cache hit still costs a single comparison. The caches of LionCore classifiers are never invalidated, as LionCore is not modified after being built. Add `Classifier.freezeFeaturesCache()` (issue #312)
* EMF: allow registering handlers for additional EAttribute types. `EMFModelImporter` and `EMFModelExporter` now convert attribute values through an `EAttributeTypeHandlerRegistry` (package `io.lionweb.emf.mapping`), configurable with `setAttributeTypeHandlers` or `registerAttributeTypeHandler`. An `EAttributeTypeHandler` defines, for some EDataTypes, how values are converted from EMF to LionWeb and back; `EAttributeTypeHandler.of`, `identity` and `asString` create handlers for a single EDataType. EInt, EString and EBoolean remain supported by default and other types still fail on import with an `UnsupportedOperationException`, so nothing changes for existing users (issue #477)
* Client: read operations can expose the repository version they were read from, to support retrieve → modify → store workflows. `LionWebBulkClient.retrieveWithVersion(ids[, depthLimit])` and `listPartitionsWithVersion()` return a `VersionedResult` (package `io.lionweb.client.api`) with the nodes (`getValue()`) and the `RepositoryVersionToken` of the `RepoVersion` message of the response (`getRepoVersion()`, null if the repository does not report it). The response is parsed once; existing methods are unchanged and have no extra cost. Nothing else changes: stores are not conditional on the version read and no conflict is detected. The HTTP bulk server now includes a `RepoVersion` message, after any other message, in the responses of `retrieve` and `listPartitions`, as lionweb-repository does, and `InMemoryServer.getCurrentVersion(repository)` returns the current version of a repository (issue #159)
* Gradle plugin: `generateLWNodeClasses` also generates, for each language, a `<Language>Serialization` class whose `register(AbstractSerialization)` method registers the language, an instantiator for each concrete generated concept class and a serializer/deserializer for each generated enumeration, so that nodes are deserialized into the generated classes without wiring each concept by hand (issue #299)
* Gradle plugin: complete the node classes generated by `generateLWNodeClasses` (issue #279):
  * The reflective API of the generated classes works for all features: `getReferenceValues` returns an empty list for unset single references, `addReferenceValue` supports single references (replacing the current value, as for dynamic nodes), `setReferenceValues` accepts one value for single references, and `removeChild(Node)`, `removeChild(Containment, int)`, `removeReferenceValue(Reference, int)` and `removeReferenceValue(Reference, ReferenceValue)` are generated, working directly on the fields. `addChild(Containment, Node)` on a single containment no longer overwrites a different single containment of the same class, and setting a single containment to null clears it
  * A getter is generated for single containments; features inherited by the extended concept from interfaces are no longer duplicated in subclasses
  * Partition observers are notified of all changes, including those to nodes added to an observed partition after the observer was registered, `setReferred` and `setResolveInfo`; the indexes reported for values added at a given position are now correct
  * Languages with structured data types can be generated: their values are represented as `StructuredDataTypeInstance`, and the `<Language>Serialization` class enables their deserialization with the new `DataTypesValuesSerialization.enableDynamicStructuredDataTypes()`. The `Language` classes include the structured data types and their fields. Properties of type `JSON` (LionWeb 2023.1) are typed as `Object`
  * The `<Language>Serialization` class registers the annotations of the language, deserialized as `DynamicAnnotationInstance`
  * **Breaking change** for code using the generated classes: optional properties of type `Integer` or `Boolean` are now typed as `java.lang.Integer` and `java.lang.Boolean` (instead of `int` and `boolean`), so that they can be unset; setting a required `Integer` or `Boolean` property to null through `setPropertyValue` throws an `IllegalArgumentException`
* Fix `AbstractClassifierInstance.removeReferenceValue(Reference, ReferenceValue)`, which notified the removal without removing the value, and `AbstractClassifierInstance.removeChild(Containment, int)`, which did not clear the parent of the removed child (issue #279)

### Version 1.5.0

The in-memory repository's bulk commands are now transactional and enforce the tree invariants of the 2024.1 bulk API (issue #466, PR #525):

* `store`, `createPartitions` and `deletePartitions` validate the whole request before changing anything: either they succeed completely, or they leave nodes, parents, partitions and the classifier index untouched
* Rejections are reported with the new `io.lionweb.client.inmemory.BulkCommandException`, a subclass of `IllegalArgumentException` carrying a `BulkMessageKind` and the message data. The HTTP server returns them as `success: false` with the specification's message kind (`ParentMissing`, `ParentMismatch`, `PartitionAlreadyExists`, `NodeIsNotPartition`, `DepthLimitIncorrect`, `IdsIncorrect`, etc.) and a `data` member. The kinds the specification leaves as TODO use names chosen here (`DuplicateNodeId`, `NodeHasMultipleParents`, `TreeCycle`, `NodeListedMoreThanOnce`, `NodeAlreadyExists`)
* Retrieve reports unknown ids as a success, with an `IdNotFound` message per id (`EmptyIdList` for an empty list), through the HTTP server and the new `InMemoryServer.retrieveReportingUnknown`. `InMemoryServer.retrieve` still throws for unknown ids, now with a `BulkCommandException` of kind `IdNotFound`
* `InMemoryServer` bulk methods take a read/write lock per repository, so callers never observe a partially applied command
* Most bulk commands of the in-memory repository are now faster than before and allocate less memory, especially when updating existing trees and deleting partitions

Breaking changes in the in-memory repository:

* `createPartitions` and `createPartitionFromChunk` no longer upsert: creating a partition that already exists fails with `PartitionAlreadyExists`
* `store` and `createPartitions` reject inputs that used to be accepted silently: inconsistent parent and children, unknown ids, nodes in two parents, cycles, non-partition nodes without a parent. A move that sends only the new parent now also removes the child from the old parent
* `deletePartitions` ignores unknown ids and rejects ids of nodes that are not partitions, instead of the reverse; partition contents, including annotations, are deleted transitively
* `listPartitionIDs` returns an immutable snapshot instead of the live list
* The delta protocol still uses the previous, non-transactional code; moving it to the transactional commands is tracked in issue #567

Other changes:

* Bulk clients: expose the messages of the responses to callers. Messages returned by successful requests (e.g. `IdNotFound`) can be received with a `ResponseMessagesListener`, set with `LionWebBulkClient.setResponseMessagesListener` or `LionWebBulkClient.Builder.withResponseMessagesListener`; the messages of failed requests are available through `BulkRequestFailureException.getMessages()`. Add `ResponseMessage` and `BulkResponseKeys` (issue #467, PR #564)
* Faster JSON deserialization: building the serialization chunk from the parsed JSON is 7–27% faster and allocates about half as much memory, with no change in behavior (PR #566)
* Add `SPEC_DEVIATIONS.md`, documenting the deviations from the specification that we chose not to fix: the JSON deserializer does not enforce the full chunk structure, because doing so would make deserialization significantly slower (issue #463, PR #565)
* Add the `emf-cli` module, a command line tool (`lionweb-emf`) to import and export Ecore metamodels and EMF models: `import-metamodel`, `export-metamodel`, `import-model` and `export-model`. Build the fat jar with `./gradlew :emf-cli:shadowJar`. The module is not published (issue #124, PR #456)

### Version 1.4.9

Generic `RuntimeException`s are replaced by more specific exceptions. Unless noted otherwise, the new exceptions are subclasses of `RuntimeException`, so existing `catch (RuntimeException e)` blocks keep working:

* `LowLevelJsonSerialization`: malformed JSON (unexpected keys, missing or non-string values, errors while reading `languages` or `nodes`) is reported with a `DeserializationException`. The error message for a language `version` that is not a string no longer refers to `key`
* `DataTypesValuesSerialization`: an unknown enumeration literal is reported with an `IllegalArgumentException`; a Java enum whose `Enumeration` is not registered, or a failure invoking `valueOf`, with an `IllegalStateException`
* `DeserializationException`: the `(String, DeserializationException)` constructor is replaced by `(String, Throwable)`. Source compatible, but code compiled against a previous version that calls the removed constructor must be recompiled
* `SerializedJsonComparisonUtils.assertEquivalentLionWebJson`: when the `actual` object does not have exactly the keys `serializationFormatVersion`, `nodes` and `languages`, an `AssertionError` is thrown, like for every other mismatch reported by this class; when the `expected` object does not, an `IllegalArgumentException`. Note that `AssertionError` is not a `RuntimeException`
* `io.lionweb.validation.LanguageValidator.ensureIsValid`: an invalid language is reported with the new `io.lionweb.validation.InvalidLanguageException`, a subclass of `IllegalArgumentException` exposing the language and the `ValidationResult`, instead of a `RuntimeException`. The message is unchanged
* `JsonSerialization.deserializeToNodes(URL)` and `NetworkUtils.getStringFromUrl`: network failures are thrown as the `IOException` both methods already declare, instead of a `RuntimeException` wrapping it. Only `IOException`s are retried

Breaking changes:

* The `io.lionweb.serialization.data` package no longer depends on `io.lionweb.language`. The factories that took language elements are removed from `MetaPointer` and `LanguageVersion` and replaced by methods on the language side, with the same semantics: `MetaPointer.from(Feature)` becomes `Feature.toMetaPointer()`, `MetaPointer.from(LanguageEntity)` becomes `LanguageEntity.toMetaPointer()`, `MetaPointer.from(IKeyed, Language)` becomes `MetaPointers.of(IKeyed, Language)` (new class `io.lionweb.language.MetaPointers`) and `LanguageVersion.fromLanguage(Language)` becomes `Language.toLanguageVersion()` (issue #539)
* The validators are moved from `io.lionweb.utils` to the new package `io.lionweb.validation`, so that `io.lionweb.utils` no longer depends on any other `io.lionweb` package (issue #539): `Validator`, `ValidationResult`, `Issue`, `IssueSeverity`, `LanguageValidator`, `InvalidLanguageException`, `NodeTreeValidator`, `ChunkValidator` and `PartitionChunkValidator`
* `io.lionweb.utils.ModelComparator` is moved to `io.lionweb.model.ModelComparator`: it compares models rather than validating them
* `io.lionweb.utils.ImplicitDependencies` is moved to `io.lionweb.lioncore.ImplicitDependencies`
* `Language.isValid()` and `Language.validate()` are removed: use `new LanguageValidator().isValid(language)` and `new LanguageValidator().validate(language)`
* `ClassifierInstanceUtils.setPropertyValueByMetaPointer` is moved to `io.lionweb.serialization.MetaPointerUtils.setPropertyValueByMetaPointer`, so that the package `io.lionweb.model` no longer depends on `io.lionweb.serialization.data` (issue #539)

Other changes:

* Remove duplicated code in the client (`ClientForBulkAPIs`, `ClientForHistoryAPIs`, `ClientForJSONLevelBulkAPIs`, `ClientForDBAdminAPIs`), in the node implementations (`AbstractNode`, `DynamicNode`, `DynamicClassifierInstance`, `M3Node`, `SerializedClassifierInstance`), in the M3 elements (`Feature`, `LanguageEntity`), in the Gradle plugin tasks (`GenerateLanguageTask`, `GenerateNodeClassesTask`) and in the server web UIs (`WebUIServer`, `DemoClientWebServer`), without changes to behavior or public API
* The build checks for duplicated code with PMD CPD (`cpdCheck` for Java, `cpdKotlinCheck` for Kotlin, both part of `check`): duplications of at least 100 tokens in production sources make the build fail
* Add `ClassifierInstance.isProxy()` (inherited by `Node`), returning `true` for placeholders of nodes that have not been loaded (`ProxyNode` overrides it) and `false` by default. Code should call it instead of checking `instanceof ProxyNode`, so that other kinds of proxy nodes can be introduced; as a result `io.lionweb.model` no longer depends on `io.lionweb.model.impl`
* Architecture tests with ArchUnit for `core`: they check the dependencies between packages against an allow-list, the layering (the model does not depend on serialization) and general coding rules (no generic exceptions, no standard streams, no `java.util.logging`, no test libraries in production code)
* Bump dependencies: guava 33.8.0, json-schema-validator 3.0.9, javapoet 0.23.0, clikt 5.2.1, kotest 6.2.7, EMF Common 2.47.0, EMF Ecore 2.44.0, Gradle 9.9.2, dokka 2.3.0 and `io.github.ben-manes.versions` 0.67.0

### Version 1.4.8

Reading serialized values is now stricter, following the 2024.1 specification. Chunks that were silently accepted before may now be rejected (issue #462):

* Property values, ids, parents, meta-pointer fields, `reference` and `resolveInfo` must be JSON strings or null: other JSON values (e.g. `"value": 123`) are reported with a `DeserializationException` instead of being read as null
* `Boolean` values must be exactly `"true"` or `"false"` (e.g. `"TRUE"` and `"1"` are rejected); a null value now stays null instead of becoming `false`
* `Integer` values must be base-10 with an optional sign, ASCII digits only and no leading zeros (e.g. `"00002"` is rejected); values outside the 32-bit range are rejected with an explicit error
* `StructuredDataType` values: missing, null, unknown or wrongly typed fields are rejected on read; writing an instance with an unset field throws `IllegalStateException` instead of writing `null`

Other changes:

* Gradle plugin: `generateLWLanguages` and `generateLWNodeClasses` no longer fail with `Unknown dependency` on languages that declare a dependency on LionCore M3 or LionCore builtins (issue #522)
* Add `io.lionweb.utils.ImplicitDependencies`, exposing the languages every language implicitly depends on (LionCore M3 and LionCore builtins) for a LionWeb version. `LanguageValidator` and the Gradle plugin now use it (issue #522)
* Add `TESTING.md`, describing the kinds of tests and how to run them, and fix the README and CONTRIBUTING files (Java versions, links)
* CI: run integration tests and javadoc within the build jobs, build the server Docker image once per functional test job, cancel superseded runs and test on Java 17 and 25 only
* Fix build warnings: use the `io.github.ben-manes.versions` plugin id and link javadoc to the Java 11 API
* Bump dependencies: gson 2.15.0, protobuf 4.36.2, guava 33.7.2, okhttp 5.5.1, json-schema-validator 3.0.8, EMF (common 2.46.0, ecore 2.43.0, xmi 2.41.0), javapoet 0.22.0, kotest 6.2.6, Gradle 9.8.2, `gradle/actions` 6.4.1 and several Gradle plugins

### Version 1.4.7

* `ChunkValidator`: check serialization format version, languages, metapointers, IDs used in relations and containment cycles; accept children and annotations outside the chunk, as the specification allows (only `PartitionChunkValidator` requires them); fix a `NullPointerException` (issues #253, #465)
* `LanguageValidator`: report languages without a version, duplicate field names in a `StructuredDataType`, containments whose type is an `Annotation`, invalid names and keys, own features whose name clashes with an inherited one, and elements of languages not listed among the (transitive) dependencies (issue #459)
* `LanguageValidator`: fix false positives in `StructuredDataType` cycle detection, e.g. when two fields use the same type (issue #460)
* `NodeTreeValidator`: report partitions that are not root nodes, and annotations applied to nodes whose classifier they do not annotate (issue #461)
* Deserialization: annotations follow the order of their parent's `annotations` list, and annotations not listed by their parent are not attached (issue #464)
* In-memory delta server: handle the five move-and-replace commands as specified in 2026.1, with the specification's error codes; deleted descendants now include annotations. Rename two move-and-replace child commands and their events to the 2026.1 names (issue #474)
* Bulk clients: omit `depthLimit` when retrieving with infinite depth, as required by the specification, and check the `success` flag of `createPartitions` and `deletePartitions` responses. Add `BulkAPIClient.INFINITE_DEPTH`; the Kotlin client's `MAX_DEPTH` is removed in its favor (issue #467)
* EMF: support annotations in the metamodel and model importers and exporters, with the encoding documented in `io.lionweb.emf.support.AnnotationsEncoding` (issue #85)
* EMF: map multi-valued `EAttribute`s at the model level, so models round-trip between EMF and LionWeb (issue #165)
* `EMFMetamodelExporter`: reuse `EPackage`s already mapped or registered in the `EPackage` registry instead of creating duplicates (issue #112)
* `LionWebArchive` improvements (issue #443):
  * Add the `LionWebArchive.Writer` streaming writer: chunks are serialized in parallel within a bounded window and written as soon as they are ready, so memory does not grow with the archive size. `store()` now uses it
  * Add an optional compression level to `store()` and `Writer` (default stays `0`), also settable on a `Writer` through `setCompressionLevel()` and readable through `getCompressionLevel()`. Uncompressed entries are now written as ZIP `STORED` entries, so no Deflater/Inflater is involved
  * `load()` opens the archive once with `ZipFile`, deserializes chunks in parallel (still passing them to the `Loader` in order, on the calling thread) and preallocates entry buffers when the size is known
  * `loadNodes()` accepts dependencies on languages already registered in the serialization, and gains an option to ignore unknown language dependencies. `TopologicalLanguageSorter.topologicalSort` gains an overload accepting a predicate for known dependencies
  * Document that empty containments and references are not stored in archives
  * Expose the format constants `STANDARD_EXTENSION`, `METADATA_PATH`, `LANGUAGES_DIRECTORY`, `PARTITIONS_DIRECTORY`, `CHUNK_EXTENSION` and `DEFAULT_COMPRESSION_LEVEL`
* Reduce the release size on Maven Central: stop publishing the `-all.jar` of `core`, `client` and `extensions` (the runnable `server-all.jar` is kept), and generate javadoc without bundled fonts on JDK 23+ (issue #441)
* Bump dependencies: Spotless 8.10.4, okhttp 5.5.0, Kotlin 2.4.21, `gradle/actions` 6.4.0

### Version 1.4.6

* Remove the unneeded `RawReferenceValue` class (issue #432)
* Fix typos in public names: rename package `io.lionweb.client.delta.messages.queries.partitcipations` to `participations`, and `LionWebArchive.LW_VERION_KEY` to `LW_VERSION_KEY`
* README: clarify Java requirements (published libraries require Java 11+, the Gradle plugin and building the project require Java 17+), fix the Maven coordinates in the usage example, and add a short project description
* Bump dependencies: kotest 6.2.3, javapoet 0.18.0, Spotless 8.9.0, ben-manes versions plugin 0.58.0, `actions/setup-java` v6, `gradle/actions` 6.2.0
* In-memory delta server: track subscriptions and the last sequence number sent to each participation. Content events are sent only to participations subscribed to the affected partitions, partition events also to participations subscribed to the partition list, and error events only to the participation that issued the command. Deleting a partition removes all subscriptions to it, as required by the specification. `ReconnectResponse` now reports the last sent sequence number. `DeltaChannel` gains `supportsTargetedEvents()` and `sendEvent(participationId, ...)` (issue #427)
* In-memory delta server: answer unsupported queries and commands with a protocol error (`Custom_notImplemented`) instead of throwing (issue #426)
* In-memory delta server: `DeleteChild` now removes the child and its descendants from the repository and reports the deleted descendants in `ChildDeleted` (issue #425)
* `DeltaClient`: support `ReplaceAnnotation` commands (`sendReplaceAnnotationCommand`) and `AnnotationReplaced` events (issue #429)
* Add tests for the `DeltaClient` commands that move children between containments of the same parent and add, delete and move annotations (issue #430)

### Version 1.4.5

* Fix how some references are saved in M3
* Make some tests more resilient to transient network errors

### Version 1.4.4

* Fix serialization of references to `LionCore-builtins` and M3 elements in LionWeb 2024.1: the target reference id is now omitted (serialized as `null`), relying on the qualified `resolveInfo` (e.g. `LionWeb.LionCore_builtins.String`) as mandated by specification section 3.4. For LionWeb 2023.1 the reference id is still kept (issue #411)
* Fix `resolveInfo` of `StructuredDataType` `Field` type references, which was serialized as the plain name (e.g. `String`) instead of the qualified autoresolve name (e.g. `LionWeb.LionCore_builtins.String`) (issue #411)

### Version 1.4.3

* Add explicit messages to all bare `Objects.requireNonNull` calls across the codebase
* Centralise Gradle build configuration: introduce `lionweb-java-conventions`, `lionweb-kotlin-conventions`, `lionweb-functional-test-conventions` convention plugins in `buildSrc` covering JVM source/target compatibility, toolchain, `mavenCentral()` repository, JUnit Platform test runner, test logging, `sourcesJar`, and the `functionalTest` suite skeleton; remove the resulting duplication from all submodule build files
* Bump Kotlin to 2.4.0
* Add `IdUtils.encodeToValidId` and `IdUtils.decodeFromValidId` for encoding/decoding valid LionWeb IDs

### Version 1.4.2

* Reorganize server package structure; introduce `HTTPBulkServer` with full RESTful bulk and inspection API endpoints
* Add integration tests for `HTTPBulkServer` bulk and inspection APIs
* Rename `LionWebClient` to `LionWebBulkClient`; remove deprecated classes and interfaces
* Remove unused `AdditionalInfoData` class
* Add `@NotNull`/`@Nullable` annotations across client APIs (`BulkRequestFailureException`, `DeltaClient`, and others) for improved null safety
* Refactor `DeltaClient` with stricter participation checks
* Bump dependencies: Kotlin 2.3.21, kotest 6.1.11, javapoet 0.16.0, OkHttp 5.3.2
* Add class-level Javadoc to all public classes and interfaces across `core`, `client`, `client-testing`, `emf`, `extensions`, and `gradle-plugin` modules
* Add `@see` links to the [LionWeb Delta API specification](https://lionweb.io/specification/delta/delta-api.html) on all delta protocol message classes
* Revised nullability annotations in the entire codebase
* Modernize Java 9+ collection factory methods: replace `Collections.emptyList/singletonList/emptyMap/emptySet` and `Arrays.asList` (for constant data) with `List.of`, `Map.of`, and `Set.of` across production sources
* Remove deprecated `lowLevelRepoClient` from `LionWebClient` (Kotlin); migrate `isNodeExisting`, `getParentId`, and `nodesByClassifier` to use `jRepoClient` directly; delete now-unused `LowLevelRepoClient`, and Kotlin-specific `ClassifierKey`/`ClassifierResult` duplicates in favour of the canonical `io.lionweb.client.api` types

### Version 1.4.1

* Align all delta messages to match the integration test expectations
* Merged CommonChecks in IdUtils
* Add support for common delta commands in DeltaClient
* Add demo utilities to validate the behavior of the delta server

### Version 1.4.0

**Breaking change:** JDK 8 support is dropped. The minimum supported runtime is now Java 11.
Tested and supported Java versions: 11, 17, 21, and 25.

* Drop JDK 8 support; minimum runtime is now Java 11; add Java 25 to the CI matrix
* Bump dependencies: protobuf 4.35.0, Guava 33.6.0-jre, Jetbrains annotations 26.1.0, testcontainers 1.21.4, emfjson 2.3.0, javapoet 0.15.0, protobuf Gradle plugin 0.10.0, vanniktech publish plugin 0.36.0
* Explicitly declare `jsr305` as `compileOnly`/`testCompileOnly` across all modules (fixes compilation after Guava removed its transitive JSR-305 dependency)
* Remove all generated protobuf message classes (`PBChunk`, `PBNode`, `PBBulkImport`, etc.) — `ProtoBufSerialization` now delegates entirely to `DirectProtoBufSerializer` / `DirectProtoBufDeserializer`; proto files and the protobuf codegen Gradle plugin are removed from `core` and `extensions`
* Add `DirectBulkImportSerializer` for bulk-import protobuf serialization without generated classes; `ExtraProtoBufSerialization.serializeBulkImportToBytes` now uses it
* Improve `DirectProtoBufDeserializer` to throw `DeserializationException` when a metapointer references an out-of-bounds language index
* Remove deprecated `ReferenceValue.setReferred()`/`setResolveInfo()` mutators (use `withReferred()`/`withResolveInfo()` builder methods instead) and `AbstractSerialization.DEFAULT_SERIALIZATION_FORMAT` constant

### Version 1.3.17

* Add end-to-end integration test for Gradle plugin code generation pipeline (db2sql language)
* Fix language topological sort ordering for cross-platform file system compatibility
* Consolidate GitHub CI workflows into a unified `ci.yml` with Java 17, 21, and 25 matrix
* Upgrade Gradle wrapper to 9.5.1
* Upgrade Spotless to 8.5.1 for Java 25 compatibility

### Version 1.3.16

* Fix issue with conflicting variables in classes generation

### Version 1.3.15

* Enable dynamic nodes in JSON serialization to support annotations
* Enhance `GenerationContext` with concept mappings and support for boolean fields
* Improve exception messages in code generation for unsupported concepts and interfaces
* Include instance ID in `Instantiator` exceptions for better diagnostics
* Introduce `InconsistentDataHandler` interface for customizable handling of inconsistent data during serialization/deserialization
* Extend `InconsistentDataHandler` to handle missing classifiers, in addition to missing properties
* Improve null and duplicate ID checks during deserialization

### Version 1.3.14

* Enable dynamic nodes in JSON serialization to support annotations
* Add `DirectProtoBufSerializer` and `DirectProtoBufDeserializer` for efficient binary serialization/deserialization
* Optimize `DirectProtoBufSerializer` with single-pass indexing and cached indexing for improved performance
* Introduce flat serialization plan in ProtoBuf serialization for improved cache locality and memory efficiency
* Extend subchunk logic to include annotations
* Extract ProtoBuf field numbers into a dedicated constants class for improved readability

### Version 1.3.13

* Refactor `Classifier`: replace stream-based feature lookups with enhanced for-loops for improved performance

### Version 1.3.12

* Optimize equality checks for `ClassifierInstances` and `ReferenceValues`
* Optimize `addAnnotation` method for improved readability and performance
* Bump org.jetbrains.dokka to 2.2.0

### Version 1.3.11

* Fix foojay toolchain resolver plugin compatibility with Gradle 9 (update to 1.0.0)
* Pre-size `SerializedClassifierInstance` feature lists from protobuf node counts to reduce allocations
* Make classifier index materialization optional in `RepositoryData` and `InMemoryServer` (default: enabled)
* Add `nodesByClassifier(limit, classifierKey)` for targeted single-classifier lookup
* Optimize `nodesByClassifier` limit slicing via `subList` instead of element-by-element iteration

### Version 1.3.10

* Upgrade Gradle wrapper to 9.4.1
* Fix encoding issues in file I/O by using explicit UTF-8 encoding instead of platform default charset
* Add support for custom charsets in JSON serialization/deserialization methods
* Fix Gradle plugin task validation errors for Gradle 9 compatibility (`@CacheableTask` on generation tasks)
* Fix code generation task to run on Java 11+ (MWE2 launcher requirement)
* Upgrade Kotlin to 2.3.20
* Upgrade org.eclipse.emf.ecore.xmi to 2.40.0
* Upgrade protobuf-java to 4.34.1
* Upgrade com.github.gmazzo.buildconfig to 6.0.9

### Version 1.3.9

* Fix null check for `registerPartitionObserver` parameter
* Fix integration test paths after lionweb-integration-testing restructure
* Performance optimization for `LanguageVersion.of` with fast path cache lookup
* Simplify `Containment` and `Property` construction by including ID in constructor
* Remove SpotBugs integration

### Version 1.3.8

* Further serialization and deserialization performance improvements
* Add classifier indexing to `RepositoryData` for efficient node retrieval
* Optimize `hashCode` caching in `ClassifierKey`
* Add O(1) `placeAt` method for efficient node sorting during deserialization

### Version 1.3.7

* Introducing benchmarks
* Tuning serialization and deserialization performance

### Version 1.3.6

* Improve performance by computing expensive `requireNonNull` exception message lazily

### Version 1.3.5

* Improvements to InMemoryServer concurrency

### Version 1.3.4

* Performance improvements to `InMemoryServer`
* Performance improvements to language model
* Performance improvements to `DynamicClassidierInstance`

### Version 1.3.3

* Performance improvements because of features caching

### Version 1.3.2
* Serializes empty features by default ([#306](https://github.com/LionWeb-io/lionweb-jvm/issues/306))
* Omit unset properties same as other unset features

### Version 1.3.1

* Fix issues in generation of classes related to conflicts with Java keywords
* Make gradle plugin configure dependencies and source sets automatically

### Version 1.3.0

* Combine LW Java and LW Kotlin to create LW JVM
* Move to Junit 5, consistently

### Version 1.2.7

* Complete classes generation from the Gradle Plugin
* Initial support for delta protocol

### Version 1.2.6

* Improve classes generation from the Gradle Plugin

### Version 1.2.5

* In generated language class, add getters for primitive types and enumerations
* Rename PrimitiveValuesSerialization to DataTypeValuesSerialization and the internal interfaces as-well: 
  PrimitiveSerializer, PrimitiveDeserializer, and PrimitiveValueSerializerAndDeserializer

### Version 1.2.4

* Refactor standardInitialization to support custom LionWeb versions

### Version 1.2.3

* Fixing and completing LanguageJavaCodeGenerator

### Version 1.2.2

* Do not register types introduced in LW 2024.1 when using LW 2023
* When comparing Chunks, check also used languages

### Version 1.2.1

* Improve generation of Language Classes from the Gradle Plugin
* Adding generation of AST Classes from the Gradle Plugin

### Version 1.2.0

* Preliminary work to support delta protocol
* Added Gradle Plugin
* Added support for LionWeb Archive

### Version 1.1.4

* Improved protobuf serialization and removed FlatBuffers support
* Introduced concurrency tests and thread-safe caching
* Extended Classifier and Annotation APIs with chaining and multiplicity validation
* Enhanced validation in ChunkValidator and RepositoryData
* Improved test coverage and documentation

### Version 1.1.3

* Added consistency checks in RepositoryData and InMemoryServer
* Enhanced error reporting and node movement handling
* Improved validation of annotations and parent relationships

### Version 1.1.2

* Refactored ChunkValidator for duplicate metapointer detection and streamlined checks
* Introduced setPropertyValue and clarified unsafe serialization operations
* Added tests for ChunkValidator and serialization logic

### Version 1.1.1

* Updated LionWeb Server dependency
* Improved validation and consistency logic across repository components
* Refined domain model handling for libraries and missing nodes

### Version 1.1.0

* Renamed SerializedChunk into SerializationChunk
* Added support for improved protobuf serialization
* Removed support for FlatBuffers serialization

### Version 1.0.7

* Add support for partition observers

### Version 1.0.6

* Considering annotation in InMemoryStorage

### Version 1.0.5

* Ensure that RepositoryData do not propose IDs of existing nodes

### Version 1.0.4

* Fixed bug in RepositoryData.ids

### Version 1.0.3

* Fixed bug in SerializedChunk.equals

### Version 1.0.2

* Internaling MetaPointers and most of SerializedPropertyValues

### Version 1.0.1

* DynamicNode: uniformly use getID() to access node IDs

### Version 1.0.0

* Reorganization of all packages
* Added In-Memory Server
* LanguageValidator now verifies consistency of LionWeb Version usages
* Made creation of languages more convenient
* Added AbstractSerialization.setAllUnavailabilityPolicies
* Added Language.getAnnotationByName
* Revised how we calculate languages to list as used languages
* Reduction of memory footprint for storing nodes

### Version 0.4.7

* Supporting limit parameter in inspection APIs
* Add possibility to remove feature from concept
* Improve support for multiple LionWeb versions in ProtobufSerialization and FlatBuffersSerialization

### Version 0.4.6

* Adding support for serializing and deserializing entire repositories

### Version 0.4.5

* Implement support for history APIs
* Adding documentation

### Version 0.4.4

* Bug fix for ClientForBulkAPIs
* Added retrieve(Node) method in LionWebRepoClient
* Introducing documentation

### Version 0.4.3

* Bug fix for ClientForBulkAPIs.retrieve

### Version 0.4.2

* Performance improvements for serialization

### Version 0.4.1

* Add support for more APIs in the repo client: DB Admin APIs and Inspection APIs

### Version 0.4.0

* Introduction of the `repo-client` and `repo-client-testing` modules

### Version 0.3.5

* Minor bug fixing

### Version 0.3.4

* Permit to load languages depending on other languages

### Version 0.3.3

* EMF conversion: various improvements
* Improvements to DynamicNode.equals

### Version 0.3.2

* Allow annotations to have children
* Remove Partition and Experimental
* EMF conversion: handle abstract flag
* EMF conversion: handle attributes with high multiplicity

## lionweb-java-2024.1-* - Version 0.3.0

Introducing support for LionWeb 2024.1

### Version 0.2.18

* Introduce support for serialization based on ProtoBuffer and FlatBuffers
* Introduce SerializationProvider

### Version 0.2.16

* Support presence of multiple references to the same proxied node during serialization

### Version 0.2.15

* Revise support for homogeneous APIs in Node, especially for references
* Introduced ClassifierInstanceUtils

### Version 0.2.14

* Improve support for annotations, in particular for M3 Nodes

### Version 0.2.13

* Minor improvements to DynamicNode
* Fixes in serialization around null parents

### Version 0.2.12

* Introducing HasSettableParent

### Version 0.2.11

* Correct serialization of enums

### Version 0.2.10

* Introducing Proxy Nodes

### Version 0.2.5

* Model is renamed in Partition
* Node.getModel is renamed in Node.getPartition

### Version 0.2.2

* Convergence of Serialized{Annotation&Node}Instance into SerializedClassifierInstance

### Version 0.2.1

* The JSON serialization is changed so that the meta-pointer under `"classifier"` appears directly after the `"id"` key-value pair.
* The internal representation of serialized nodes was simplified.

## lionweb-java-2023.1-* - Version 0.2.0

This is the first release based on the new artifact ids (which now include the specifications version), which indicate support for the specification of LionWeb released under version 2023.1.

At this stage support for the M1 and M2 APIs is relatively complete. Support for annotations may need refinements. Some constraints may not yet been verified.
Import and export from and to EMF is a work in progress.
