package io.lionweb.server.bulk

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.lionweb.LionWebVersion
import io.lionweb.client.api.BulkResponseKeys
import io.lionweb.client.api.ClassifierKey
import io.lionweb.client.api.ClassifierResult
import io.lionweb.client.api.HistorySupport
import io.lionweb.client.api.RepositoryConfiguration
import io.lionweb.client.api.RepositoryVersionToken
import io.lionweb.client.inmemory.BulkCommandException
import io.lionweb.client.inmemory.BulkMessageKind
import io.lionweb.client.inmemory.InMemoryServer
import io.lionweb.serialization.LowLevelJsonSerialization
import io.lionweb.serialization.data.SerializationChunk
import io.lionweb.serialization.data.SerializedClassifierInstance
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.zip.GZIPInputStream

class HTTPBulkServer(
    val inMemoryServer: InMemoryServer,
    val port: Int,
) {
    private val gson = GsonBuilder().serializeNulls().create()
    private val lowLevelJsonSerialization = LowLevelJsonSerialization()
    private var server: HttpServer? = null

    fun start(): HttpServer {
        val newServer = HttpServer.create(InetSocketAddress(port), 0)
        newServer.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (e: Throwable) {
                exchange.sendJson(HttpURLConnection.HTTP_INTERNAL_ERROR, failure(e.message ?: e.javaClass.name))
            }
        }
        newServer.executor = null
        newServer.start()
        server = newServer
        return newServer
    }

    fun stop() {
        server?.stop(0)
        server = null
    }

    private fun handle(exchange: HttpExchange) {
        exchange.responseHeaders.set("Access-Control-Allow-Origin", "*")
        if (exchange.requestMethod == "OPTIONS") {
            exchange.responseHeaders.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            exchange.responseHeaders.set("Access-Control-Allow-Headers", "Content-Type, Content-Encoding, Authorization")
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_NO_CONTENT, -1)
            return
        }

        when (exchange.requestURI.path) {
            "/bulk/ids" -> exchange.requireCommand(distributable = false) { handleIds(exchange) }
            "/bulk/listPartitions" -> exchange.requireCommand(distributable = false) { handleListPartitions(exchange) }
            "/bulk/createPartitions" -> exchange.requireCommand(distributable = true) { handleCreatePartitions(exchange) }
            "/bulk/deletePartitions" -> exchange.requireCommand(distributable = true) { handleDeletePartitions(exchange) }
            "/bulk/store" -> exchange.requireCommand(distributable = true) { handleStore(exchange) }
            "/bulk/retrieve" -> exchange.requireCommand(distributable = false) { handleRetrieve(exchange) }
            "/inspection/nodesByClassifier" -> exchange.requireMethod("GET") { handleNodesByClassifier(exchange) }
            "/inspection/nodesByLanguage" -> exchange.requireMethod("GET") { handleNodesByLanguage(exchange) }
            "/createRepository" -> exchange.requireMethod("POST") { handleCreateRepository(exchange) }
            "/deleteRepository" -> exchange.requireMethod("POST") { handleDeleteRepository(exchange) }
            "/createDatabase" -> exchange.requireMethod("POST") { exchange.sendJson(HttpURLConnection.HTTP_OK, success()) }
            "/listRepositories" -> exchange.requireMethod("POST") { handleListRepositories(exchange) }
            else -> exchange.sendJson(HttpURLConnection.HTTP_NOT_FOUND, failure("Unknown endpoint: ${exchange.requestURI.path}"))
        }
    }

    private fun handleIds(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val count = exchange.queryParam(PARAM_COUNT)?.toIntOrNull() ?: 0
        val ids =
            synchronized(inMemoryServer) {
                inMemoryServer.ids(repository, count)
            }
        val response = success()
        response.add(MEMBER_IDS, JsonArray().also { ids.forEach(it::add) })
        exchange.sendJson(HttpURLConnection.HTTP_OK, response)
    }

    /**
     * Since the 2026.1 specification, listPartitions accepts a depthLimit like retrieve: when it is omitted, the partitions
     * are returned with all their descendants.
     */
    private fun handleListPartitions(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val depthLimit = exchange.depthLimit()
        val (nodes, version) =
            synchronized(inMemoryServer) {
                val partitionIds = inMemoryServer.listPartitionIDs(repository)
                val nodes =
                    if (partitionIds.isEmpty()) {
                        emptyList()
                    } else {
                        inMemoryServer.retrieve(repository, partitionIds, depthLimit)
                    }
                nodes to inMemoryServer.getCurrentVersion(repository)
            }
        exchange.sendJson(HttpURLConnection.HTTP_OK, chunkResponse(repository, nodes).withRepoVersion(version))
    }

    private fun handleCreatePartitions(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val chunk = exchange.readSerializationChunk()
        val version =
            synchronized(inMemoryServer) {
                inMemoryServer.createPartitionFromChunk(repository, chunk.classifierInstances)
            }
        exchange.sendJson(HttpURLConnection.HTTP_OK, success(version))
    }

    private fun handleDeletePartitions(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val ids =
            JsonParser.parseString(exchange.readRequestBodyText()).asJsonArray.map {
                it.asString
            }
        val version =
            synchronized(inMemoryServer) {
                inMemoryServer.deletePartitions(repository, ids)
            }
        exchange.sendJson(HttpURLConnection.HTTP_OK, success(version))
    }

    private fun handleStore(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val chunk = exchange.readSerializationChunk()
        val version =
            synchronized(inMemoryServer) {
                inMemoryServer.store(repository, chunk.classifierInstances)
            }
        exchange.sendJson(HttpURLConnection.HTTP_OK, success(version))
    }

    private fun handleRetrieve(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val limit = exchange.depthLimit()
        val idsObject = JsonParser.parseString(exchange.readRequestBodyText()).asJsonObject
        val ids =
            try {
                idsObject.getAsJsonArray(MEMBER_IDS)?.map {
                    require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
                    it.asString
                } ?: emptyList()
            } catch (e: RuntimeException) {
                throw BulkCommandException(
                    BulkMessageKind.IDS_INCORRECT,
                    "The ids parameter must be a list of strings",
                    mapOf(DATA_NODE_IDS to (idsObject.get(MEMBER_IDS)?.toString() ?: "null")),
                )
            }
        if (ids.isEmpty()) {
            // Validate the repository name and the depth limit even if there is nothing to retrieve
            val version = synchronized(inMemoryServer) { inMemoryServer.getCurrentVersion(repository) }
            val response = chunkResponse(repository, emptyList())
            response.getAsJsonArray(MEMBER_MESSAGES).add(message(BulkMessageKind.EMPTY_ID_LIST.kindName, "Empty id list", emptyMap()))
            exchange.sendJson(HttpURLConnection.HTTP_OK, response.withRepoVersion(version))
            return
        }
        val (result, version) =
            synchronized(inMemoryServer) {
                inMemoryServer.retrieveReportingUnknown(repository, ids, limit) to inMemoryServer.getCurrentVersion(repository)
            }
        val response = chunkResponse(repository, result.nodes)
        result.unknownIds.forEach {
            response.getAsJsonArray(MEMBER_MESSAGES).add(
                message(
                    BulkMessageKind.ID_NOT_FOUND.kindName,
                    "Node with id $it does not exist",
                    mapOf(
                        DATA_NODE_ID to it,
                    ),
                ),
            )
        }
        exchange.sendJson(HttpURLConnection.HTTP_OK, response.withRepoVersion(version))
    }

    private fun handleNodesByClassifier(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val limit = exchange.queryParam(PARAM_LIMIT)?.toIntOrNull()
        val results =
            synchronized(inMemoryServer) {
                inMemoryServer.nodesByClassifier(repository, limit)
            }
        val response = JsonArray()
        results.entries.forEach { (key, result) ->
            response.add(classifierResultJson(key, result))
        }
        exchange.sendJson(HttpURLConnection.HTTP_OK, response)
    }

    private fun handleNodesByLanguage(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val limit = exchange.queryParam(PARAM_LIMIT)?.toIntOrNull()
        val results =
            synchronized(inMemoryServer) {
                inMemoryServer.nodesByLanguage(repository, limit)
            }
        val response = JsonArray()
        results.entries.forEach { (language, result) ->
            response.add(
                classifierResultJson(result).also {
                    it.addProperty(MEMBER_LANGUAGE, language)
                },
            )
        }
        exchange.sendJson(HttpURLConnection.HTTP_OK, response)
    }

    private fun handleCreateRepository(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        val lionWebVersion =
            exchange.queryParam(PARAM_LIONWEB_VERSION)?.let(LionWebVersion::fromValue)
                ?: LionWebVersion.currentVersion
        val history = HistorySupport.fromBoolean(exchange.queryParam(PARAM_HISTORY)?.toBooleanStrictOrNull() ?: false)
        synchronized(inMemoryServer) {
            inMemoryServer.createRepository(RepositoryConfiguration(repository, lionWebVersion, history))
        }
        exchange.sendJson(HttpURLConnection.HTTP_OK, success())
    }

    private fun handleDeleteRepository(exchange: HttpExchange) {
        val repository = exchange.requiredQueryParam(PARAM_REPOSITORY)
        synchronized(inMemoryServer) {
            inMemoryServer.deleteRepository(repository)
        }
        exchange.sendJson(HttpURLConnection.HTTP_OK, success())
    }

    private fun handleListRepositories(exchange: HttpExchange) {
        val repositories =
            synchronized(inMemoryServer) {
                inMemoryServer.listRepositories()
            }
        val response = success()
        val repositoriesJson = JsonArray()
        repositories.forEach { repository ->
            repositoriesJson.add(
                JsonObject().also {
                    it.addProperty(MEMBER_NAME, repository.name)
                    it.addProperty(MEMBER_LIONWEB_VERSION, repository.lionWebVersion.versionString)
                    it.addProperty(MEMBER_HISTORY, repository.historySupport.toBoolean())
                },
            )
        }
        response.add(MEMBER_REPOSITORIES, repositoriesJson)
        exchange.sendJson(HttpURLConnection.HTTP_OK, response)
    }

    private fun HttpExchange.requireMethod(
        method: String,
        handler: () -> Unit,
    ) {
        if (requestMethod != method) {
            sendResponseHeaders(HttpURLConnection.HTTP_BAD_METHOD, -1)
            return
        }
        try {
            handler()
        } catch (e: BulkCommandException) {
            sendJson(HttpURLConnection.HTTP_BAD_REQUEST, failure(e.kind.kindName, e.message ?: e.kind.kindName, e.data))
        } catch (e: IllegalArgumentException) {
            sendJson(HttpURLConnection.HTTP_BAD_REQUEST, failure(e.message ?: e.javaClass.name))
        }
    }

    /**
     * Run the handler of a bulk command. The command id (2026.1) is optional, as clients of earlier versions do not send it,
     * and it is echoed in the response. The additional infos of the request (2026.1), sent as a JSON array in the
     * additionalInfos query parameter, are validated but otherwise ignored: in particular, those to distribute are not
     * copied to delta events.
     */
    private fun HttpExchange.requireCommand(
        distributable: Boolean,
        handler: () -> Unit,
    ) {
        requireMethod("POST") {
            checkRequestAdditionalInfos(distributable)
            handler()
        }
    }

    private fun HttpExchange.checkRequestAdditionalInfos(distributable: Boolean) {
        val value = queryParam(PARAM_ADDITIONAL_INFOS) ?: return
        val infos =
            try {
                JsonParser.parseString(value)
            } catch (e: RuntimeException) {
                null
            }
        require(infos != null && infos.isJsonArray) { "The additionalInfos parameter must be a JSON array" }
        infos.asJsonArray.forEach { info ->
            require(info.isJsonObject) { "Each additional info must be a JSON object" }
            val kind = info.asJsonObject.get(MESSAGE_KIND)
            require(kind != null && kind.isJsonPrimitive && kind.asJsonPrimitive.isString) {
                "Each additional info must have a kind"
            }
            val distribute = info.asJsonObject.get(MESSAGE_DISTRIBUTE)
            val distributed =
                distribute != null && distribute.isJsonPrimitive && distribute.asJsonPrimitive.isBoolean && distribute.asBoolean
            require(distributable || !distributed) {
                "Additional infos can be distributed only by createPartitions, deletePartitions and store"
            }
        }
    }

    /**
     * The depth limit is optional (no limit when omitted), and otherwise it must be an integer >= 0.
     * Values too big for an Int are as good as no limit.
     */
    private fun HttpExchange.depthLimit(): Int {
        val value = queryParam(PARAM_DEPTH_LIMIT) ?: return Int.MAX_VALUE
        val number = value.toBigIntegerOrNull()
        if (number == null || number.signum() < 0) {
            throw BulkCommandException(
                BulkMessageKind.DEPTH_LIMIT_INCORRECT,
                "The depth limit must be an integer >= 0, but it is '$value'",
                mapOf(PARAM_DEPTH_LIMIT to value),
            )
        }
        return if (number.bitLength() > 31) Int.MAX_VALUE else number.toInt()
    }

    // The chunk is read while it is received, without holding its text in memory
    private fun HttpExchange.readSerializationChunk(): SerializationChunk =
        lowLevelJsonSerialization.deserializeSerializationBlock(requestBodyStream())

    private fun HttpExchange.readRequestBodyText(): String = requestBodyStream().bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun HttpExchange.requestBodyStream(): InputStream =
        if (requestHeaders.getFirst("Content-Encoding")?.equals("gzip", ignoreCase = true) == true) {
            GZIPInputStream(requestBody)
        } else {
            requestBody
        }

    private fun chunkResponse(
        repository: String,
        nodes: List<SerializedClassifierInstance>,
    ): JsonObject {
        val lionWebVersion = inMemoryServer.getRepositoryConfiguration(repository).lionWebVersion
        val chunk = LowLevelJsonSerialization.groupNodesIntoSerializationBlock(nodes, lionWebVersion)
        val response = success()
        response.add(MEMBER_CHUNK, lowLevelJsonSerialization.serializeToJsonElement(chunk))
        return response
    }

    private fun classifierResultJson(
        key: ClassifierKey,
        result: ClassifierResult,
    ): JsonObject =
        classifierResultJson(result).also {
            it.addProperty(MEMBER_LANGUAGE, key.languageKey)
            it.addProperty(MEMBER_CLASSIFIER, key.classifierKey)
        }

    private fun classifierResultJson(result: ClassifierResult): JsonObject =
        JsonObject().also {
            it.add(MEMBER_IDS, JsonArray().also { ids -> result.ids.forEach(ids::add) })
            it.addProperty(MEMBER_SIZE, result.size)
        }

    private fun success(version: RepositoryVersionToken? = null): JsonObject =
        JsonObject().also {
            it.addProperty(MEMBER_SUCCESS, true)
            it.addMessages(JsonArray().also { messages -> version?.let { v -> messages.add(repoVersionMessage(v)) } })
        }

    /**
     * Add the messages of a response, under both the name of the 2026.1 specification (additionalInfos) and the one of
     * earlier versions (messages), for the clients of earlier versions. The same array is used for both, so that messages
     * added later appear under both names.
     */
    private fun JsonObject.addMessages(messages: JsonArray) {
        add(MEMBER_ADDITIONAL_INFOS, messages)
        add(MEMBER_MESSAGES, messages)
    }

    /**
     * Append the RepoVersion message to a successful response of a read command, so that clients know which
     * version of the repository they read. It is added after the other messages.
     */
    private fun JsonObject.withRepoVersion(version: RepositoryVersionToken): JsonObject =
        also { it.getAsJsonArray(MEMBER_MESSAGES).add(repoVersionMessage(version)) }

    private fun failure(message: String): JsonObject = failure(KIND_ERROR, message, emptyMap())

    private fun failure(
        kind: String,
        message: String,
        data: Map<String, String>,
    ): JsonObject =
        JsonObject().also {
            it.addProperty(MEMBER_SUCCESS, false)
            it.addMessages(JsonArray().also { messages -> messages.add(message(kind, message, data)) })
        }

    private fun message(
        kind: String,
        message: String,
        data: Map<String, String>,
    ): JsonObject =
        JsonObject().also { error ->
            error.addProperty(MESSAGE_KIND, kind)
            error.addProperty(MESSAGE_TEXT, message)
            if (data.isNotEmpty()) {
                error.add(MESSAGE_DATA, JsonObject().also { d -> data.forEach { (k, v) -> d.addProperty(k, v) } })
            }
        }

    private fun repoVersionMessage(version: RepositoryVersionToken): JsonObject {
        val numericVersion = version.token.substringAfterLast("-").toLongOrNull() ?: 0L
        return JsonObject().also {
            it.addProperty(MESSAGE_KIND, KIND_REPO_VERSION)
            it.add(
                MESSAGE_DATA,
                JsonObject().also { data ->
                    data.addProperty(DATA_VERSION, numericVersion)
                },
            )
        }
    }

    private fun HttpExchange.sendJson(
        statusCode: Int,
        body: JsonObject,
    ) {
        if (requestURI.path.startsWith(BULK_PATH_PREFIX)) {
            queryParam(PARAM_COMMAND_ID)?.let { body.addProperty(MEMBER_COMMAND_ID, it) }
        }
        sendJson(statusCode, gson.toJson(body))
    }

    private fun HttpExchange.sendJson(
        statusCode: Int,
        body: JsonArray,
    ) {
        sendJson(statusCode, gson.toJson(body))
    }

    private fun HttpExchange.sendJson(
        statusCode: Int,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        sendResponseHeaders(statusCode, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun HttpExchange.queryParam(name: String): String? = queryParams()[name]

    private fun HttpExchange.requiredQueryParam(name: String): String =
        queryParam(name) ?: throw IllegalArgumentException("Missing query parameter: $name")

    private fun HttpExchange.queryParams(): Map<String, String> =
        requestURI.rawQuery
            ?.split("&")
            ?.filter { it.isNotBlank() }
            ?.associate {
                val parts = it.split("=", limit = 2)
                val key = URLDecoder.decode(parts[0], Charsets.UTF_8)
                val value = URLDecoder.decode(parts.getOrElse(1) { "" }, Charsets.UTF_8)
                key to value
            } ?: emptyMap()

    private companion object {
        // Query parameters
        const val PARAM_REPOSITORY = "repository"
        const val PARAM_COUNT = "count"
        const val PARAM_LIMIT = "limit"
        const val PARAM_DEPTH_LIMIT = "depthLimit"
        const val PARAM_LIONWEB_VERSION = "lionWebVersion"
        const val PARAM_HISTORY = "history"
        const val PARAM_COMMAND_ID = BulkResponseKeys.COMMAND_ID
        const val PARAM_ADDITIONAL_INFOS = BulkResponseKeys.REQUEST_ADDITIONAL_INFOS

        const val BULK_PATH_PREFIX = "/bulk/"

        // Members of request and response bodies
        const val MEMBER_SUCCESS = BulkResponseKeys.SUCCESS
        const val MEMBER_MESSAGES = BulkResponseKeys.MESSAGES
        const val MEMBER_ADDITIONAL_INFOS = BulkResponseKeys.ADDITIONAL_INFOS
        const val MEMBER_COMMAND_ID = BulkResponseKeys.COMMAND_ID
        const val MEMBER_CHUNK = "chunk"
        const val MEMBER_IDS = "ids"
        const val MEMBER_LANGUAGE = "language"
        const val MEMBER_CLASSIFIER = "classifier"
        const val MEMBER_SIZE = "size"
        const val MEMBER_REPOSITORIES = "repositories"
        const val MEMBER_NAME = "name"
        const val MEMBER_LIONWEB_VERSION = "lionweb_version"
        const val MEMBER_HISTORY = "history"

        // Members of response messages
        const val MESSAGE_KIND = BulkResponseKeys.MESSAGE_KIND
        const val MESSAGE_TEXT = BulkResponseKeys.MESSAGE_TEXT
        const val MESSAGE_DATA = BulkResponseKeys.MESSAGE_DATA
        const val MESSAGE_DISTRIBUTE = BulkResponseKeys.MESSAGE_DISTRIBUTE

        // Message kinds not covered by BulkMessageKind
        const val KIND_ERROR = "Error"
        const val KIND_REPO_VERSION = BulkResponseKeys.REPO_VERSION_KIND

        // Keys of message data
        const val DATA_NODE_ID = "nodeId"
        const val DATA_NODE_IDS = "nodeIds"
        const val DATA_VERSION = BulkResponseKeys.REPO_VERSION_VERSION
    }
}
