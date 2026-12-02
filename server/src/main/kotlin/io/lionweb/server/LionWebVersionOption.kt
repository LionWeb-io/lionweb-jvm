package io.lionweb.server

import com.github.ajalt.clikt.core.ParameterHolder
import com.github.ajalt.clikt.parameters.options.OptionWithValues
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import io.lionweb.LionWebVersion

/**
 * The `--lionweb-version` option shared by the server commands. It accepts every version string of
 * [LionWebVersion] (e.g. `2023.1`, `2024.1`), so new versions become available without changes
 * here, and defaults to [LionWebVersion.currentVersion].
 */
fun ParameterHolder.lionWebVersionOption(): OptionWithValues<LionWebVersion, LionWebVersion, LionWebVersion> =
    option(
        "--lionweb-version",
        help = "LionWeb version to use (default: ${LionWebVersion.currentVersion.versionString})",
    ).choice(LionWebVersion.entries.associateBy { it.versionString })
        .default(LionWebVersion.currentVersion, defaultForHelp = LionWebVersion.currentVersion.versionString)
