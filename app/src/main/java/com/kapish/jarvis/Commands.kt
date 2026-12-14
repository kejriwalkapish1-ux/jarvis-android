package com.kapish.jarvis

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Commands {
    private val jokes = listOf(
        "I would tell you a UDP joke, but you might not get it.",
        "Why do programmers prefer dark mode? Because light attracts bugs.",
        "I asked the cat for the Wi-Fi password. It said: meow, case sensitive."
    )

    private val sites = mapOf(
        "youtube" to "https://www.youtube.com",
        "google" to "https://www.google.com",
        "github" to "https://github.com",
        "gmail" to "https://mail.google.com",
        "instagram" to "https://www.instagram.com",
        "whatsapp" to "https://web.whatsapp.com",
        "spotify" to "https://open.spotify.com",
        "netflix" to "https://www.netflix.com",
        "amazon" to "https://www.amazon.in"
    )

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun fmt(p: String) = SimpleDateFormat(p, Locale.getDefault()).format(Date())

    private fun go(c: Context, uri: String) {
        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun http(url: String): String {
        val conn = URL(url).openConnection()
        conn.setRequestProperty("User-Agent", "JarvisApp/1.0")
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        return conn.getInputStream().bufferedReader().use { it.readText() }
    }

    private fun bg(reply: (String) -> Unit, work: () -> String) {
        Thread {
            val out = try {
                work()
            } catch (e: Exception) {
                "I couldn't reach the internet."
            }
            reply(out)
        }.start()
    }

    private fun openApp(c: Context, name: String): Boolean {
        val pm = c.packageManager
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(probe, 0)
        val q = name.lowercase(Locale.ROOT).trim()
        val hit = apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.ROOT) == q }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.ROOT).contains(q) }
            ?: return false
        val launch = pm.getLaunchIntentForPackage(hit.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(launch)
        return true
    }

    private fun calc(l: String): String? {
        val r = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(\\+|-|\\*|x|times|plus|minus|/|divided by)\\s*(-?\\d+(?:\\.\\d+)?)").find(l)
            ?: return null
        val a = r.groupValues[1].toDouble()
        val b = r.groupValues[3].toDouble()
        val v = when (r.groupValues[2]) {
            "+", "plus" -> a + b
            "-", "minus" -> a - b
            "*", "x", "times" -> a * b
            else -> if (b == 0.0) return "You can't divide by zero." else a / b
        }
        return if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else String.format(Locale.US, "%.4f", v)
    }

    private fun weather(city: String): String {
        val g = JSONObject(http("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + enc(city)))
        val results = g.optJSONArray("results") ?: return "I could not find $city."
        val p = results.getJSONObject(0)
        val w = JSONObject(
            http(
                "https://api.open-meteo.com/v1/forecast?latitude=${p.getDouble("latitude")}&longitude=${p.getDouble("longitude")}&current=temperature_2m,wind_speed_10m"
            )
        ).getJSONObject("current")
        return "${p.getString("name")}: ${w.getDouble("temperature_2m")} degrees, wind ${w.getDouble("wind_speed_10m")} kilometres per hour."
    }

    private fun wiki(topic: String): String? {
        val j = JSONObject(http("https://en.wikipedia.org/api/rest_v1/page/summary/" + enc(topic.replace(' ', '_'))))
        val e = j.optString("extract", "")
        if (e.isEmpty()) return null
        return e.split(". ").take(2).joinToString(". ").let { if (it.endsWith(".")) it else "$it." }
    }

    fun run(c: Context, raw: String, reply: (String) -> Unit) {
        val l = raw.lowercase(Locale.ROOT).trim()
        fun m(p: String) = Regex(p).find(l)

        if (l.isEmpty()) return reply("Yes?")
        if (m("^(hi|hello|hey)\\b") != null) return reply("At your service.")
        if (m("who are you|your name") != null) return reply("I am Jarvis, your assistant.")
        if (m("what can you do|\\bhelp\\b") != null)
            return reply("I can open apps, search the web, play music on YouTube, set timers, check the weather and battery, control the flashlight and volume, and do simple maths.")
        if (m("\\btime\\b") != null && m("timer") == null) return reply("It is " + fmt("h:mm a"))
        if (m("\\bdate\\b|what day") != null) return reply(fmt("EEEE, d MMMM"))
        if (m("joke") != null) return reply(jokes.random())
        if (m("battery") != null) {
            val b = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            return reply("Battery is at ${b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} percent.")
        }
        if (m("flashlight|torch") != null) {
            val on = m("\\b(off|disable)\\b") == null
            return try {
                val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                cm.setTorchMode(cm.cameraIdList[0], on)
                reply(if (on) "Flashlight on." else "Flashlight off.")
            } catch (e: Exception) {
                reply("I couldn't control the flashlight.")
            }
        }
        if (m("volume") != null) {
            val a = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val up = m("\\b(up|raise|increase|louder)\\b") != null
            repeat(3) {
                a.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
            }
            return reply(if (up) "Volume up." else "Volume down.")
        }
        m("(?:timer|remind me in|countdown)(?: for)? (\\d+) ?(second|sec|minute|min|hour|hr)")?.let { r ->
            val n = r.groupValues[1].toInt()
            val u = r.groupValues[2][0]
            val s = if (u == 'h') n * 3600 else if (u == 'm') n * 60 else n
            c.startActivity(
                Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, s)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return reply("Timer set for $n ${r.groupValues[2]}${if (n == 1) "" else "s"}.")
        }
        m("weather(?: in| for| at)? (.+)")?.let { r ->
            val city = r.groupValues[1]
            return bg(reply) { weather(city) }
        }
        m("^(?:play|listen to) (.+)")?.let { r ->
            go(c, "https://www.youtube.com/results?search_query=" + enc(r.groupValues[1]))
            return reply("Playing ${r.groupValues[1]} on YouTube.")
        }
        m("^(?:navigate to|directions to|take me to|where is) (.+)")?.let { r ->
            go(c, "geo:0,0?q=" + enc(r.groupValues[1]))
            return reply("Opening maps for ${r.groupValues[1]}.")
        }
        m("^(?:search|google|look up|find)(?: for)? (.+)")?.let { r ->
            go(c, "https://www.google.com/search?q=" + enc(r.groupValues[1]))
            return reply("Searching for ${r.groupValues[1]}.")
        }
        m("^(?:open|launch|start) (.+)")?.let { r ->
            val name = r.groupValues[1].trim()
            if (openApp(c, name)) return reply("Opening $name.")
            val site = sites[name.removeSuffix(".com")]
            if (site != null) {
                go(c, site)
                return reply("Opening $name.")
            }
            go(c, "https://www.google.com/search?q=" + enc(name))
            return reply("I couldn't find an app called $name, so I searched for it.")
        }
        calc(l)?.let { return reply("That is $it.") }
        m("^(?:who is|who was|what is|what are|what's|tell me about|define) (.+?)\\??$")?.let { r ->
            val topic = r.groupValues[1]
            return bg(reply) { wiki(topic) ?: "I couldn't find anything on $topic." }
        }
        if (m("thank") != null) return reply("Always.")
        go(c, "https://www.google.com/search?q=" + enc(raw))
        reply("I don't have a command for that, so I searched the web.")
    }
}
