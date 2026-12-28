package android.webkit

// The SDK exposes WebResourceError's constructor only to this package.
// Keep the fake in the JVM test source set, outside the app's APK.
internal class TestWebResourceError(private val code: Int) : WebResourceError() {
    override fun getErrorCode(): Int = code
    override fun getDescription(): CharSequence = "error-$code"
}
