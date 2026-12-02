@file:JvmName("LionWebServer")

package io.lionweb.server

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.validate
import com.github.ajalt.clikt.parameters.types.int
import io.lionweb.client.api.HistorySupport
import io.lionweb.client.api.RepositoryConfiguration
import io.lionweb.client.inmemory.InMemoryServer
import io.lionweb.server.bulk.HTTPBulkServer
import io.lionweb.server.delta.WebSocketDeltaServer
import io.lionweb.server.ui.MessageLog
import io.lionweb.server.ui.WebUIServer

class LionWebServerCommand : CliktCommand(name = "lionweb-server") {
    private val wsPort by option("--ws-port", help = "WebSocket port for the delta protocol")
        .int()
        .default(9240)

    private val httpPort by option("--http-port", help = "HTTP port for the bulk protocol")
        .int()
        .default(9239)

    private val repository by option("--repository", help = "Repository name to create on startup")
        .default("repo")
        .validate { require(it.isNotBlank()) { "The repository name should not be blank" } }

    private val webUi by option("--web-ui", help = "Enable the web UI (HTTP dashboard)")
        .flag(default = false)

    private val webUIPort by option("--web-port", help = "HTTP port for the web UI (requires --web-ui)")
        .int()
        .default(9241)

    private val lionWebVersion by lionWebVersionOption()

    override fun run() {
        val inMemoryServer = InMemoryServer()
        inMemoryServer.createRepository(
            RepositoryConfiguration(repository, lionWebVersion, HistorySupport.DISABLED),
        )

        val messageLog = MessageLog()
        val maxAttempts = 10
        for (attempt in 1..maxAttempts) {
            val candidate = WebSocketDeltaServer(wsPort, inMemoryServer, repository, messageLog)
            candidate.start()
            try {
                candidate.awaitStart()
                break
            } catch (e: IllegalStateException) {
                val reason = e.cause?.message ?: e.message
                if (attempt < maxAttempts) {
                    echo(
                        "Failed to start WebSocket server on port $wsPort ($reason), retrying in 5s… (attempt $attempt/$maxAttempts)",
                        err = true,
                    )
                    Thread.sleep(5_000)
                } else {
                    echo("Failed to start WebSocket server on port $wsPort after $maxAttempts attempts: $reason", err = true)
                    return
                }
            }
        }
        echo(
            "LionWeb Delta Server listening on port $wsPort " +
                "(repository: $repository, LionWeb version: ${lionWebVersion.versionString})",
        )

        val httpBulkServer = HTTPBulkServer(inMemoryServer, httpPort)
        httpBulkServer.start()
        Runtime.getRuntime().addShutdownHook(
            Thread {
                httpBulkServer.stop()
            },
        )

        if (webUi) {
            val uiServer = WebUIServer(webUIPort, inMemoryServer, messageLog)
            uiServer.start()
            echo("Web UI available at http://localhost:$webUIPort")
        }

        // Block until interrupted
        Thread.currentThread().join()
    }
}

fun main(args: Array<String>) = LionWebServerCommand().main(args)
