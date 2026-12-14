import java.io.File
import java.io.OutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/**
 * Downloads one file and refuses it unless its checksum is the one the build names, so a test
 * server built from it is the same on every machine.
 */
abstract class VerifiedDownload : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    /** The algorithm and the hex digest, for example `SHA-256:8de7...`. */
    @get:Input
    abstract val checksum: Property<String>

    @get:OutputFile
    abstract val target: RegularFileProperty

    @TaskAction
    fun download() {
        val source = url.get()
        val (algorithm, expected) = checksum.get().split(':', limit = 2)
        val file = target.get().asFile
        file.parentFile.mkdirs()
        val partial = File(file.parentFile, file.name + ".part")
        try {
            val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
            val request = HttpRequest.newBuilder(URI.create(source)).header("User-Agent", "gradle-build").GET().build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofFile(partial.toPath()))
            if (response.statusCode() != 200) {
                throw GradleException("GET $source returned HTTP ${response.statusCode()}.")
            }
            val actual = digest(algorithm, partial)
            if (!actual.equals(expected, ignoreCase = true)) {
                throw GradleException("$source has $algorithm $actual, but the build expects $expected.")
            }
            Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
        logger.lifecycle("Downloaded ${file.name}, $algorithm $expected.")
    }

    private fun digest(algorithm: String, file: File): String {
        val digest = MessageDigest.getInstance(algorithm)
        DigestInputStream(file.inputStream(), digest).use { it.transferTo(OutputStream.nullOutputStream()) }
        return HexFormat.of().formatHex(digest.digest())
    }
}
