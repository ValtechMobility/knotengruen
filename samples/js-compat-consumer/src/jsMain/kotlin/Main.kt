import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Exported next to the consumer's own API (Kotlin/JS consumers may generate TypeScript definitions). */
@OptIn(ExperimentalJsExport::class)
@JsExport
fun consumerVersion(): String = "js-compat-consumer"

fun main() {
    // the library's own Ktor 2.1.3 client next to Knotengruen (created only: no network access in the check)
    HttpClient(Js).close()
    MainScope().launch {
        val debug = runConsumerFlow { kotlin.js.Date.now().toLong() }
        println("DEBUG: $debug")
        check("hello from Kotlin 2.0.21" in debug && "consumer" in debug) { "unexpected debug message: $debug" }
        println("CONSUMER OK")
    }
}
