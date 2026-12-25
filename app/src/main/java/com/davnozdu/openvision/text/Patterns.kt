package com.davnozdu.openvision.text

import java.util.concurrent.ConcurrentHashMap

private val ready = ConcurrentHashMap<String, Regex>()

/** For patterns written where they are used: each is compiled only once. Only for constant ones. */
internal fun re(pattern: String): Regex = ready[pattern] ?: Regex(pattern).also { ready[pattern] = it }
