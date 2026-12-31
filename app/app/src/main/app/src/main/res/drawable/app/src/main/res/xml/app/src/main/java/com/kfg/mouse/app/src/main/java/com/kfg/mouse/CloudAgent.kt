package com.kfg.mouse

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class AgentDecision(
    val action: String,
    val x: Int = 0,
    val y: Int = 0,
    val text: String = "",
    val direction: String = "down",
    val thought: String = "",
    val error: String? = null
)

object CloudAgent {

    fun nextAction(
        apiKey: String,
        model: String,
        userGoal: String,
        screenElements: String,
        history: List<String>,
        screenWidth: Int,
        screenHeight: Int
    ): AgentDecision {
        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val systemInstruction = """
                You are KFG Mouse, an Android phone automation agent.
                Screen size: ${screenWidth}x${screenHeight}.
                Decide the SINGLE next action to accomplish the user's goal.
                Return ONLY a JSON object with fields:
                {
                  "action": "click" | "type" | "scroll" | "back" | "home" | "open_app" | "wait" | "done",
                  "x": integer pixel x (for click or type),
                  "y": integer pixel y (for click or type),
                  "text": string (text to type, app name for open_app, or final summary for done),
                  "direction": "up" | "down" (only for scroll),
                  "thought": short Arabic status phrase for the user
                }
                Rules:
                - Use "open_app" first when the user wants a specific app (e.g. "YouTube", "WhatsApp", "Settings", "الإعدادات").
                - For "type", provide the target input box (x, y) and the text.
                - Use "done" as soon as the task is complete.
            """.trimIndent()

            val promptText = """
                User goal: $userGoal
                Previous actions: ${history.takeLast(5).joinToString(" -> ")}
                Current UI elements:
                $screenElements
            """.trimIndent()

            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                ))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.1)
                    put("responseMimeType", "application/json")
                })
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }

            if (code !in 200..299) {
                return AgentDecision("done", error = "خطأ API ($code)")
            }

            val root = JSONObject(body)
            val rawText = root.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val json = JSONObject(rawText)
            AgentDecision(
                action = json.optString("action", "done"),
                x = json.optInt("x", 0),
                y = json.optInt("y", 0),
                text = json.optString("text", ""),
                direction = json.optString("direction", "down"),
                thought = json.optString("thought", "")
            )
        } catch (e: Exception) {
            AgentDecision("done", error = "تعذر الاتصال: ${e.localizedMessage ?: "خطأ"}")
        }
    }
}
