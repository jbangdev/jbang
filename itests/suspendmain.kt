///usr/bin/env jbang "$0" "$@" ; exit $?

suspend fun main() {
    println(greeting())
}

suspend fun greeting(): String {
    return "SUSPEND SUCCESS!"
}
