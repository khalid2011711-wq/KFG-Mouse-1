package com.kfg.mouse

import org.json.JSONArray
import org.json.JSONObject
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
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.setRequestProperty("x-goog-api-key", apiKey)

            val rules = "You are KFG Mouse, an Android phone automation agent. " +
                "Screen size: ${screenWidth}x${screenHeight}. " +
                "Decide the SINGLE next action for the user's goal. " +
                "Return ONLY a JSON object with fields: " +
                "action (click, type, scroll, back, home, open_app, wait, done), " +
                "x (integer), y (integer), " +
                "text (text to type, app name for open_app, or summary for done), " +
                "direction (up or down), " +
                "thought (short Arabic status). " +
                "Use open_app when the user wants a specific app. " +
                "Use done as soon as the task is complete."

            val prompt = "User goal: $userGoal\n" +
                "Previous actions: ${history.takeLast(5).joinToString(" -> ")}\n" +
                "Current UI elements:\n$screenElements"

            fun textParts(value: String) =
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", value)))

            val config = JSONObject()
                .put("temperature", 0.1)
                .put("responseMimeType", "application/json")

            val payload = JSONObject()
                .put("systemInstruction", textParts(rules))
                .put("contents", JSONArray().put(textParts(prompt)))
                .put("generationConfig", config)

            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                return AgentDecision("done", error = "خطأ API ($code)")
            }

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }

            val rawText = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")

            val json = JSONObject(rawText.substring(rawText.indexOf('{'), rawText.lastIndexOf('}') + 1))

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
// END
