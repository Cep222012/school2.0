package ru.school.bell

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.util.concurrent.TimeUnit

private val http = OkHttpClient.Builder().readTimeout(90, TimeUnit.SECONDS).build()

/** Вызывать вне главного потока. Возвращает {subject, date, task}. */
fun recognize(image: String, mime: String, gemini: Boolean, url: String, model: String, key: String, subjects: String, task: String? = null): JSONObject {
    val prompt = task ?: ("Распознай домашнее задание на фото. Сегодня ${java.time.LocalDate.now()}. Предметы: $subjects. " +
        "Ответь только JSON с полями subject, date (ГГГГ-ММ-ДД или пусто), task.")
    val body: JSONObject
    val request = Request.Builder()
    if (gemini) {
        val parts = JSONArray().put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", mime).put("data", image)))
        body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
        request.url("${url.trimEnd('/')}/models/$model:generateContent").header("x-goog-api-key", key)
    } else {
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:$mime;base64,$image")))
        body = JSONObject().put("model", model).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        request.url("${url.trimEnd('/')}/chat/completions").header("Authorization", "Bearer $key")
    }
    http.newCall(request.post(body.toString().toRequestBody("application/json".toMediaType())).build()).execute().use { r ->
        val text = r.body!!.string()
        check(r.isSuccessful) { "Ошибка ${r.code}: ${text.take(200)}" }
        val json = JSONObject(text)
        val answer = if (gemini) json.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
            else json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        return JSONObject(answer.substring(answer.indexOf('{'), answer.lastIndexOf('}') + 1))
    }
}
