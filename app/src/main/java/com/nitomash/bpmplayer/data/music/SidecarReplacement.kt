package com.nitomash.bpmplayer.data.music

internal fun <T> replaceSidecar(
    create: () -> T,
    write: (T) -> Unit,
    backup: () -> T?,
    publish: (T) -> Unit,
    restore: (T) -> Unit,
    delete: (T) -> Unit,
) {
    var temporary: T? = null
    var previous: T? = null
    var published = false
    try {
        val created = create()
        temporary = created
        write(created)
        previous = backup()
        publish(created)
        published = true
        previous?.let { runCatching { delete(it) } }
    } finally {
        if (!published) {
            previous?.let { runCatching { restore(it) } }
            temporary?.let { runCatching { delete(it) } }
        }
    }
}
