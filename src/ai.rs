//! Gabungan 4 AI: semua dijawab paralel, lalu satu AI "juri" menggabungkan
//! jawaban terbaik menjadi satu jawaban final.
use anyhow::{anyhow, Result};
use base64::Engine;
use once_cell::sync::Lazy;
use serde::Deserialize;
use serde_json::{json, Value};
use std::time::Duration;

#[derive(Clone, Default, Deserialize)]
pub struct Config {
    #[serde(default)]
    pub groq: String, // V1
    #[serde(default)]
    pub gemini: String, // V2
    #[serde(default)]
    pub cohere: String, // V3
    #[serde(default)]
    pub openrouter: String, // V4
}

#[derive(Clone)]
pub struct Msg {
    pub role: String, // "user" | "assistant"
    pub text: String,
}

const SYSTEM: &str = "Kamu asisten yang teliti. Jawab dalam bahasa yang sama dengan pertanyaan. \
Untuk soal hitungan/logika, kerjakan langkah demi langkah lalu tulis jawaban akhir dengan jelas. Ringkas dan akurat.";

static HTTP: Lazy<reqwest::Client> = Lazy::new(|| {
    reqwest::Client::builder()
        .timeout(Duration::from_secs(60))
        .build()
        .expect("http client")
});

fn b64(b: &[u8]) -> String {
    base64::engine::general_purpose::STANDARD.encode(b)
}

async fn finish(resp: reqwest::Response, pointer: &str) -> Result<String> {
    let status = resp.status();
    let v: Value = resp.json().await.unwrap_or(Value::Null);
    if !status.is_success() {
        let detail = v.to_string();
        let short: String = detail.chars().take(160).collect();
        return Err(anyhow!("HTTP {} {}", status.as_u16(), short));
    }
    v.pointer(pointer)
        .and_then(|x| x.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| anyhow!("respons kosong"))
}

async fn openai_compat(
    url: &str,
    key: &str,
    model: &str,
    msgs: &[Msg],
    img: Option<&[u8]>,
) -> Result<String> {
    let mut arr = vec![json!({"role": "system", "content": SYSTEM})];
    for (i, m) in msgs.iter().enumerate() {
        let last = i + 1 == msgs.len();
        let content = match (last, img) {
            (true, Some(bytes)) => json!([
                {"type": "text", "text": m.text},
                {"type": "image_url", "image_url": {"url": format!("data:image/jpeg;base64,{}", b64(bytes))}}
            ]),
            _ => json!(m.text),
        };
        arr.push(json!({"role": m.role, "content": content}));
    }
    let resp = HTTP
        .post(url)
        .bearer_auth(key)
        .json(&json!({"model": model, "messages": arr, "temperature": 0.3}))
        .send()
        .await?;
    finish(resp, "/choices/0/message/content").await
}

async fn gemini(key: &str, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    let mut contents = vec![];
    for (i, m) in msgs.iter().enumerate() {
        let last = i + 1 == msgs.len();
        let role = if m.role == "assistant" { "model" } else { "user" };
        let mut parts = vec![json!({"text": m.text})];
        if let (true, Some(bytes)) = (last, img) {
            parts.push(json!({"inline_data": {"mime_type": "image/jpeg", "data": b64(bytes)}}));
        }
        contents.push(json!({"role": role, "parts": parts}));
    }
    let resp = HTTP
        .post("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent")
        .header("x-goog-api-key", key)
        .json(&json!({
            "systemInstruction": {"parts": [{"text": SYSTEM}]},
            "contents": contents
        }))
        .send()
        .await?;
    finish(resp, "/candidates/0/content/parts/0/text").await
}

async fn cohere(key: &str, msgs: &[Msg]) -> Result<String> {
    let mut arr = vec![json!({"role": "system", "content": SYSTEM})];
    for m in msgs {
        arr.push(json!({"role": m.role, "content": m.text}));
    }
    let resp = HTTP
        .post("https://api.cohere.com/v2/chat")
        .bearer_auth(key)
        .json(&json!({"model": "command-a-03-2025", "messages": arr}))
        .send()
        .await?;
    finish(resp, "/message/content/0/text").await
}

async fn call(name: &str, cfg: &Config, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    match name {
        "Gemini" => gemini(&cfg.gemini, msgs, img).await,
        "Groq" => {
            let model = if img.is_some() {
                "meta-llama/llama-4-scout-17b-16e-instruct"
            } else {
                "llama-3.3-70b-versatile"
            };
            openai_compat("https://api.groq.com/openai/v1/chat/completions", &cfg.groq, model, msgs, img).await
        }
        "OpenRouter" => {
            openai_compat("https://openrouter.ai/api/v1/chat/completions", &cfg.openrouter, "openai/gpt-4o-mini", msgs, img).await
        }
        "Cohere" => cohere(&cfg.cohere, msgs).await,
        _ => Err(anyhow!("provider tidak dikenal")),
    }
}

pub async fn ensemble(cfg: &Config, msgs: &[Msg], img: Option<&[u8]>) -> String {
    let mut names: Vec<&str> = vec![];
    if !cfg.gemini.is_empty() { names.push("Gemini"); }
    if !cfg.groq.is_empty() { names.push("Groq"); }
    if !cfg.openrouter.is_empty() { names.push("OpenRouter"); }
    if !cfg.cohere.is_empty() && img.is_none() { names.push("Cohere"); } // Cohere di sini hanya teks
    if names.is_empty() {
        return "⚠️ Belum ada API Key. Isi dulu di menu aplikasi.".into();
    }

    let img_hint;
    let msgs_used: Vec<Msg> = if img.is_some() {
        img_hint = "Tulis ulang soal yang terbaca di gambar secara singkat, lalu jawab.";
        let mut v = msgs.to_vec();
        if let Some(last) = v.last_mut() {
            last.text = format!("{}\n\n{}", last.text, img_hint);
        }
        v
    } else {
        msgs.to_vec()
    };

    let results = futures::future::join_all(
        names.iter().map(|n| async { (*n, call(n, cfg, &msgs_used, img).await) }),
    )
    .await;

    let mut ok: Vec<(&str, String)> = vec![];
    let mut errs: Vec<String> = vec![];
    for (n, r) in results {
        match r {
            Ok(t) => ok.push((n, t)),
            Err(e) => errs.push(format!("{}: {}", n, e)),
        }
    }
    if ok.is_empty() {
        return format!("⚠️ Semua AI gagal:\n{}", errs.join("\n"));
    }
    if ok.len() == 1 {
        return ok.remove(0).1;
    }

    // Juri: pilih AI terkuat yang tersedia
    let question = msgs.last().map(|m| m.text.clone()).unwrap_or_default();
    let mut prompt = format!("Pertanyaan pengguna:\n{}\n\n", question);
    for (i, (n, t)) in ok.iter().enumerate() {
        prompt.push_str(&format!("=== Kandidat {} ({}) ===\n{}\n\n", i + 1, n, t));
    }
    prompt.push_str(
        "Tugasmu: bandingkan semua kandidat, periksa sendiri bagian yang berbeda (fakta/hitungan), \
buang kesalahan, lalu tulis SATU jawaban final terbaik. Jangan sebut 'kandidat'. Ringkas dan jelas.",
    );
    let judge_msgs = vec![Msg { role: "user".into(), text: prompt }];
    for judge in ["Gemini", "Groq", "OpenRouter", "Cohere"] {
        if !names.contains(&judge) && !(judge == "Cohere" && !cfg.cohere.is_empty()) {
            continue;
        }
        if let Ok(t) = call(judge, cfg, &judge_msgs, None).await {
            return t;
        }
    }
    ok.into_iter().max_by_key(|(_, t)| t.len()).map(|(_, t)| t).unwrap_or_default()
}
