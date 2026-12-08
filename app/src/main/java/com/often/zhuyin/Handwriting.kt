package com.often.zhuyin

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink

/** Offline handwriting via ML Kit Digital Ink (needs Google Play services + one-time model download). */
object Handwriting {
    private var model: DigitalInkRecognitionModel? = null
    private var recognizer: DigitalInkRecognizer? = null
    var status: String = "尚未載入手寫模型"
        private set

    private fun ensure(): Boolean {
        if (recognizer != null) return true
        val tags = listOf("zh-Hant", "zh-Hani", "zh-Hani-CN", "zh-Hans", "zh")
        for (tag in tags) {
            try {
                val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(tag)
                if (id != null) {
                    val m = DigitalInkRecognitionModel.builder(id).build()
                    model = m
                    recognizer = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(m).build())
                    return true
                }
            } catch (t: Throwable) {
                // try next tag
            }
        }
        status = "此手機無法使用手寫辨識（缺少 Google 服務）"
        return false
    }

    fun download(onDone: (Boolean, String) -> Unit) {
        try {
            if (!ensure()) {
                onDone(false, status)
                return
            }
            val m = model!!
            val mgr = RemoteModelManager.getInstance()
            mgr.isModelDownloaded(m).addOnSuccessListener { downloaded ->
                if (downloaded) {
                    status = "手寫模型已就緒"
                    onDone(true, status)
                } else {
                    status = "正在下載手寫模型…"
                    mgr.download(m, DownloadConditions.Builder().build())
                        .addOnSuccessListener {
                            status = "手寫模型已就緒"
                            onDone(true, status)
                        }
                        .addOnFailureListener {
                            status = "手寫模型下載失敗，請檢查網路"
                            onDone(false, status)
                        }
                }
            }.addOnFailureListener {
                status = "無法檢查手寫模型"
                onDone(false, status)
            }
        } catch (t: Throwable) {
            status = "手寫功能無法使用：" + (t.message ?: "")
            onDone(false, status)
        }
    }

    fun recognize(strokes: List<List<HandwriteView.Pt>>, onResult: (List<String>) -> Unit, onError: (String) -> Unit) {
        try {
            if (!ensure()) {
                onError(status)
                return
            }
            val ib = Ink.builder()
            for (s in strokes) {
                val sb = Ink.Stroke.builder()
                for (p in s) sb.addPoint(Ink.Point.create(p.x, p.y, p.t))
                ib.addStroke(sb.build())
            }
            recognizer!!.recognize(ib.build())
                .addOnSuccessListener { r ->
                    val list = ArrayList<String>()
                    for (c in r.candidates) list.add(c.text)
                    onResult(list)
                }
                .addOnFailureListener {
                    onError("辨識失敗，請先下載手寫模型")
                }
        } catch (t: Throwable) {
            onError("手寫功能無法使用")
        }
    }
}
