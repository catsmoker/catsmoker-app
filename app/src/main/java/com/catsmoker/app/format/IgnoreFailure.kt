package com.catsmoker.app.format

/**
 * Runs [block] and discards anything it throws.
 *
 * The name is the contract. A bare `runCatching { ... }` whose `Result` is dropped reads as an
 * oversight and triggers the compiler's unused-result checker; this call says the failure has no
 * observer by design (teardown, capability probes, best-effort logging). Nothing is logged and
 * nothing is returned — a path that must report a failure has to return a result of its own.
 */
inline fun ignoreFailure(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}
