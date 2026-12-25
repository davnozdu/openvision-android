package com.davnozdu.openvision

import com.davnozdu.openvision.text.Lesson
import org.json.JSONObject

/** What the owner has taught, see [com.davnozdu.openvision.text.Learned]. */
object Lessons : JsonStore<Lesson>("lessons.json",
    { JSONObject().put("phrase", it.phrase).put("command", it.command).put("agreed", it.agreed).put("refused", it.refused) },
    { Lesson(it.getString("phrase"), it.getString("command"), it.getInt("agreed"), it.getBoolean("refused")) })
