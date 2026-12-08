//! Gabungan AI: V1 Groq, V2 Gemini, V3 Cohere, V4 OpenRouter, V5 = AI APA SAJA.
//! Semua dijawab paralel, lalu satu AI "juri" menggabungkan jawaban terbaik.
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
    #[serde(default)]
    pub custom: String, // V5: API key AI apa saja
    #[serde(default)]
    pub custom_provider: String, // "auto" atau id provider (openai, anthropic, ...)
    #[serde(default)]
    pub custom_model: String, // opsional
    #[serde(default)]
    pub custom_url: String, // opsional (endpoint kompatibel OpenAI)
    #[serde(default)]
    pub gemini_model: String, // opsional: ganti model Gemini (V2)
    #[serde(default)]
    pub groq_model: String, // opsional: model teks Groq (V1)
    #[serde(default)]
    pub groq_vision_model: String, // opsional: model gambar Groq (V1)
    #[serde(default)]
    pub openrouter_model: String, // opsional: model OpenRouter (V4)
}

/// Pakai isian pengguna bila ada, kalau kosong pakai bawaan.
fn pick<'a>(user: &'a str, default: &'a str) -> &'a str {
    let u = user.trim();
    if u.is_empty() { default } else { u }
}

#[derive(Clone)]
pub struct Msg {
    pub role: String, // "user" | "assistant"
    pub text: String,
}

const SYSTEM: &str = "Kamu asisten yang teliti. Jawab dalam bahasa yang sama dengan pertanyaan. \
Untuk soal hitungan/logika, kerjakan langkah demi langkah lalu tulis jawaban akhir dengan jelas. Ringkas dan akurat.";

const SYSTEM_VISION: &str = "Kamu asisten yang teliti DAN BISA MELIHAT GAMBAR yang dilampirkan pengguna. \
Selalu analisis gambar itu langsung; jangan pernah bilang kamu tidak bisa melihat atau membaca gambar. \
Jika gambar berisi soal, baca lalu jawab dengan benar (hitungan/logika dikerjakan langkah demi langkah). \
Jika gambar berisi objek, hewan, tumbuhan, tempat, ilustrasi atau teks, sebutkan dan jelaskan apa yang terlihat. \
Jangan menebak identitas orang dari wajah. Jawab dalam bahasa yang sama dengan pertanyaan. Ringkas dan akurat.";

fn sys(has_img: bool) -> &'static str {
    if has_img { SYSTEM_VISION } else { SYSTEM }
}

static HTTP: Lazy<reqwest::Client> = Lazy::new(|| {
    reqwest::Client::builder()
        .timeout(Duration::from_secs(90))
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
        let short: String = detail.chars().take(600).collect();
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
    temp: Option<f64>,
) -> Result<String> {
    let mut arr = vec![json!({"role": "system", "content": sys(img.is_some())})];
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
    let mut body = json!({"model": model, "messages": arr});
    if let Some(t) = temp {
        body["temperature"] = json!(t);
    }
    let resp = HTTP.post(url).bearer_auth(key).json(&body).send().await?;
    finish(resp, "/choices/0/message/content").await
}

/// Google kadang menolak model lama dengan pesan "... use models/NAMA-BARU".
/// Ambil NAMA-BARU itu dan coba sekali lagi otomatis.
fn suggested_model(err: &str) -> Option<String> {
    let i = err.find("use models/")? + "use models/".len();
    let name: String = err[i..]
        .chars()
        .take_while(|c| c.is_ascii_alphanumeric() || *c == '.' || *c == '-' || *c == '_')
        .collect();
    if name.is_empty() { None } else { Some(name) }
}

async fn gemini(key: &str, model: &str, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    match gemini_once(key, model, msgs, img).await {
        Err(e) => {
            let text = e.to_string();
            match suggested_model(&text) {
                Some(m) if m != model => gemini_once(key, &m, msgs, img).await,
                _ => Err(e),
            }
        }
        ok => ok,
    }
}

async fn gemini_once(key: &str, model: &str, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    let mut contents = vec![];
    for (i, m) in msgs.iter().enumerate() {
        let last = i + 1 == msgs.len();
        let role = if m.role == "assistant" { "model" } else { "user" };
        let mut parts = vec![];
        if let (true, Some(bytes)) = (last, img) {
            parts.push(json!({"inline_data": {"mime_type": "image/jpeg", "data": b64(bytes)}}));
        }
        parts.push(json!({"text": m.text}));
        contents.push(json!({"role": role, "parts": parts}));
    }
    let url = format!("https://generativelanguage.googleapis.com/v1beta/models/{}:generateContent", model);
    let resp = HTTP
        .post(url)
        .header("x-goog-api-key", key)
        .json(&json!({
            "systemInstruction": {"parts": [{"text": sys(img.is_some())}]},
            "contents": contents
        }))
        .send()
        .await?;
    finish(resp, "/candidates/0/content/parts/0/text").await
}

async fn cohere(key: &str, model: &str, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    let mut arr = vec![json!({"role": "system", "content": sys(img.is_some())})];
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
        .post("https://api.cohere.com/v2/chat")
        .bearer_auth(key)
        .json(&json!({"model": model, "messages": arr}))
        .send()
        .await?;
    finish(resp, "/message/content/0/text").await
}

async fn anthropic(url: &str, key: &str, model: &str, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    let mut arr = vec![];
    for (i, m) in msgs.iter().enumerate() {
        let last = i + 1 == msgs.len();
        let role = if m.role == "assistant" { "assistant" } else { "user" };
        let content = match (last, img) {
            (true, Some(bytes)) => json!([
                {"type": "image", "source": {"type": "base64", "media_type": "image/jpeg", "data": b64(bytes)}},
                {"type": "text", "text": m.text}
            ]),
            _ => json!(m.text),
        };
        arr.push(json!({"role": role, "content": content}));
    }
    let resp = HTTP
        .post(url)
        .header("x-api-key", key)
        .header("anthropic-version", "2023-06-01")
        .json(&json!({"model": model, "max_tokens": 2048, "system": sys(img.is_some()), "messages": arr}))
        .send()
        .await?;
    finish(resp, "/content/0/text").await
}

// ---------------------------------------------------------------- V5: AI apa saja

#[derive(Clone, Copy, PartialEq)]
enum Kind {
    OpenAi,
    Anthropic,
    Gemini,
    Cohere,
}

struct Custom {
    kind: Kind,
    url: String,
    model: String,        // model untuk teks
    vision_model: String, // model untuk gambar
    vision: bool,
    key: String,
    label: String,
}

/// (jenis API, endpoint, model teks, model gambar atau None bila tidak mendukung gambar)
fn provider_info(id: &str) -> Option<(Kind, &'static str, &'static str, Option<&'static str>)> {
    use Kind::*;
    Some(match id {
        "openai" => (OpenAi, "https://api.openai.com/v1/chat/completions", "gpt-4o-mini", Some("gpt-4o-mini")),
        "anthropic" => (Anthropic, "https://api.anthropic.com/v1/messages", "claude-haiku-4-5", Some("claude-haiku-4-5")),
        "gemini" => (Gemini, "", "gemini-2.5-flash", Some("gemini-2.5-flash")),
        "groq" => (
            OpenAi,
            "https://api.groq.com/openai/v1/chat/completions",
            "llama-3.3-70b-versatile",
            Some("meta-llama/llama-4-scout-17b-16e-instruct"),
        ),
        "openrouter" => (OpenAi, "https://openrouter.ai/api/v1/chat/completions", "openai/gpt-4o-mini", Some("openai/gpt-4o-mini")),
        "deepseek" => (OpenAi, "https://api.deepseek.com/chat/completions", "deepseek-chat", None),
        "mistral" => (OpenAi, "https://api.mistral.ai/v1/chat/completions", "mistral-small-latest", Some("mistral-small-latest")),
        "xai" => (OpenAi, "https://api.x.ai/v1/chat/completions", "grok-4", Some("grok-4")),
        "together" => (OpenAi, "https://api.together.xyz/v1/chat/completions", "meta-llama/Llama-3.3-70B-Instruct-Turbo", None),
        "cerebras" => (OpenAi, "https://api.cerebras.ai/v1/chat/completions", "llama-3.3-70b", None),
        "perplexity" => (OpenAi, "https://api.perplexity.ai/chat/completions", "sonar", None),
        "nvidia" => (OpenAi, "https://integrate.api.nvidia.com/v1/chat/completions", "meta/llama-3.3-70b-instruct", None),
        "cohere" => (Cohere, "https://api.cohere.com/v2/chat", "command-a-03-2025", None),
        "custom" => (OpenAi, "", "", Some("")),
        _ => return None,
    })
}

/// Tebak penyedia dari awalan key.
fn detect_provider(key: &str) -> &'static str {
    let k = key.trim();
    if k.starts_with("sk-ant-") { "anthropic" }
    else if k.starts_with("AIza") || k.starts_with("AQ.") { "gemini" }
    else if k.starts_with("gsk_") { "groq" }
    else if k.starts_with("sk-or-") { "openrouter" }
    else if k.starts_with("xai-") { "xai" }
    else if k.starts_with("pplx-") { "perplexity" }
    else if k.starts_with("csk-") { "cerebras" }
    else if k.starts_with("nvapi-") { "nvidia" }
    else if k.starts_with("sk-") { "openai" }
    else { "" }
}

fn resolve_custom(cfg: &Config) -> Result<Custom> {
    let key = cfg.custom.trim().to_string();
    let user_url = cfg.custom_url.trim().to_string();
    let user_model = cfg.custom_model.trim().to_string();
    let mut id = cfg.custom_provider.trim().to_lowercase();
    if id.is_empty() || id == "auto" {
        id = if !user_url.is_empty() { "custom".into() } else { detect_provider(&key).into() };
    }
    if id.is_empty() {
        return Err(anyhow!("jenis AI V5 tidak dikenali dari key. Pilih provider, atau isi Base URL dan Model"));
    }
    let (kind, def_url, def_model, def_vision) = provider_info(&id).ok_or_else(|| anyhow!("provider V5 tidak dikenal: {}", id))?;

    let mut url = if user_url.is_empty() { def_url.to_string() } else { user_url };
    if kind == Kind::OpenAi && !url.is_empty() && !url.ends_with("/chat/completions") {
        url = format!("{}/chat/completions", url.trim_end_matches('/'));
    }
    if kind == Kind::Anthropic && !url.ends_with("/messages") {
        url = format!("{}/v1/messages", url.trim_end_matches('/'));
    }
    if id == "custom" && url.is_empty() {
        return Err(anyhow!("isi Base URL untuk provider kustom"));
    }
    let (model, vision_model, vision) = if !user_model.is_empty() {
        (user_model.clone(), user_model, true)
    } else if id == "custom" {
        return Err(anyhow!("isi nama Model untuk provider kustom"));
    } else {
        (def_model.to_string(), def_vision.unwrap_or(def_model).to_string(), def_vision.is_some())
    };
    Ok(Custom { kind, url, model, vision_model, vision, key, label: id })
}

async fn call_custom(cfg: &Config, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    let c = resolve_custom(cfg)?;
    if img.is_some() && !c.vision {
        return Err(anyhow!("{} tidak mendukung gambar", c.label));
    }
    let model = if img.is_some() { c.vision_model.as_str() } else { c.model.as_str() };
    match c.kind {
        Kind::OpenAi => {
            // temperature tidak dikirim: sebagian model baru menolaknya
            openai_compat(&c.url, &c.key, model, msgs, img, None).await
        }
        Kind::Anthropic => anthropic(&c.url, &c.key, model, msgs, img).await,
        Kind::Gemini => gemini(&c.key, model, msgs, img).await,
        Kind::Cohere => cohere(&c.key, model, msgs, img).await,
    }
}

// ---------------------------------------------------------------- panggilan per penyedia

async fn call(name: &str, cfg: &Config, msgs: &[Msg], img: Option<&[u8]>) -> Result<String> {
    match name {
        "Gemini" => gemini(&cfg.gemini, pick(&cfg.gemini_model, "gemini-2.5-flash"), msgs, img).await,
        "Groq" => {
            let model = if img.is_some() {
                pick(&cfg.groq_vision_model, "meta-llama/llama-4-scout-17b-16e-instruct")
            } else {
                pick(&cfg.groq_model, "llama-3.3-70b-versatile")
            };
            openai_compat("https://api.groq.com/openai/v1/chat/completions", &cfg.groq, model, msgs, img, Some(0.3)).await
        }
        "OpenRouter" => {
            openai_compat(
                "https://openrouter.ai/api/v1/chat/completions",
                &cfg.openrouter,
                pick(&cfg.openrouter_model, "openai/gpt-4o-mini"),
                msgs,
                img,
                Some(0.3),
            )
            .await
        }
        "Cohere" => cohere(&cfg.cohere, "command-a-03-2025", msgs, None).await,
        "Custom" => call_custom(cfg, msgs, img).await,
        _ => Err(anyhow!("provider tidak dikenal")),
    }
}

/// Jawaban "saya tidak bisa melihat gambar" dari model yang tidak mendukung gambar.
fn is_refusal(t: &str) -> bool {
    let l = t.to_lowercase();
    const PATS: [&str; 18] = [
        "tidak bisa melihat gambar",
        "tidak dapat melihat atau",
        "tidak dapat membaca atau menganalisis gambar",
        "tidak dapat menganalisis gambar",
        "tidak bisa menganalisis gambar",
        "tidak dapat membaca gambar",
        "tidak bisa membaca gambar",
        "tidak dapat memproses gambar",
        "tidak dapat mengakses gambar",
        "tidak dapat melihat gambar",
        "tidak dapat membaca atau melihat",
        "belum bisa melihat gambar",
        "can't see the image",
        "cannot see the image",
        "can't view images",
        "cannot view images",
        "unable to view",
        "cannot analyze images",
    ];
    PATS.iter().any(|p| l.contains(p))
}

pub async fn ensemble(cfg: &Config, msgs: &[Msg], img: Option<&[u8]>) -> String {
    ensemble_ex(cfg, msgs, img, false).await
}

pub async fn ensemble_ex(cfg: &Config, msgs: &[Msg], img: Option<&[u8]>, hint: bool) -> String {
    let mut names: Vec<&str> = vec![];
    if !cfg.gemini.is_empty() { names.push("Gemini"); }
    if !cfg.groq.is_empty() { names.push("Groq"); }
    if !cfg.openrouter.is_empty() { names.push("OpenRouter"); }
    if !cfg.cohere.is_empty() && img.is_none() { names.push("Cohere"); } // Cohere bawaan hanya teks
    if !cfg.custom.is_empty() {
        let skip = img.is_some() && resolve_custom(cfg).map(|c| !c.vision).unwrap_or(false);
        if !skip { names.push("Custom"); }
    }
    if names.is_empty() {
        return if img.is_some() && (!cfg.cohere.is_empty() || !cfg.custom.is_empty()) {
            "⚠️ AI yang aktif tidak mendukung gambar. Isi API Key Gemini (V2), Groq (V1), OpenRouter (V4), atau V5 dengan model yang bisa melihat gambar.".into()
        } else {
            "⚠️ Belum ada API Key. Isi dulu di menu aplikasi.".into()
        };
    }

    let msgs_used: Vec<Msg> = if img.is_some() && hint {
        let mut v = msgs.to_vec();
        if let Some(last) = v.last_mut() {
            last.text = format!("{}\n\nTulis ulang soal yang terbaca di gambar secara singkat, lalu jawab.", last.text);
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
            Ok(t) => {
                if img.is_some() && is_refusal(&t) {
                    errs.push(format!("{}: model ini tidak bisa membaca gambar", n));
                } else {
                    ok.push((n, t));
                }
            }
            Err(e) => errs.push(format!("{}: {}", n, e)),
        }
    }
    if ok.is_empty() {
        return format!("⚠️ Semua AI gagal:\n{}", errs.join("\n"));
    }
    if ok.len() == 1 {
        return ok.remove(0).1;
    }

    // Juri: pilih AI yang tersedia. Pada mode gambar, juri ikut MELIHAT gambarnya.
    let question = msgs.last().map(|m| m.text.clone()).unwrap_or_default();
    let mut prompt = format!("Pertanyaan pengguna:\n{}\n\n", question);
    for (i, (n, t)) in ok.iter().enumerate() {
        prompt.push_str(&format!("=== Kandidat {} ({}) ===\n{}\n\n", i + 1, n, t));
    }
    prompt.push_str(
        "Tugasmu: bandingkan semua kandidat, periksa sendiri bagian yang berbeda (fakta/hitungan), \
buang kesalahan, lalu tulis SATU jawaban final terbaik. Jangan sebut 'kandidat'. Pertahankan FORMAT keluaran persis seperti yang diminta pada pertanyaan (misalnya JSON saja). Ringkas dan jelas.",
    );
    if img.is_some() {
        prompt.push_str(" Gambar asli terlampir: lihat sendiri gambarnya untuk memastikan kebenaran. Jangan pernah menjawab bahwa kamu tidak bisa melihat gambar.");
    }
    let judge_msgs = vec![Msg { role: "user".into(), text: prompt }];
    for judge in ["Gemini", "OpenRouter", "Groq", "Custom", "Cohere"] {
        if !names.contains(&judge) {
            continue;
        }
        if let Ok(t) = call(judge, cfg, &judge_msgs, img).await {
            if img.is_some() && is_refusal(&t) {
                continue;
            }
            return t;
        }
    }
    ok.into_iter().max_by_key(|(_, t)| t.len()).map(|(_, t)| t).unwrap_or_default()
}


// ---------------------------------------------------------------- Auto jawab (INJECT)

fn extract_json(s: &str) -> Option<Value> {
    let a = s.find('{')?;
    let b = s.rfind('}')?;
    if b <= a {
        return None;
    }
    serde_json::from_str::<Value>(&s[a..=b]).ok()
}

/// Minta satu AI penglihat menunjuk titik (skala 0-1000) pada gambar.
async fn locate(cfg: &Config, img: &[u8], what: &str) -> Option<(f64, f64)> {
    let prompt = format!(
        "{} Koordinat dalam skala 0-1000 relatif terhadap gambar (x ke kanan, y ke bawah). \
Balas HANYA JSON: {{\"x\":123,\"y\":456}}. Jika tidak ditemukan balas {{\"x\":-1,\"y\":-1}}.",
        what
    );
    let msgs = vec![Msg { role: "user".into(), text: prompt }];
    for name in ["Gemini", "OpenRouter", "Groq", "Custom"] {
        let have = match name {
            "Gemini" => !cfg.gemini.is_empty(),
            "OpenRouter" => !cfg.openrouter.is_empty(),
            "Custom" => !cfg.custom.is_empty(),
            _ => !cfg.groq.is_empty(),
        };
        if !have {
            continue;
        }
        if let Ok(t) = call(name, cfg, &msgs, Some(img)).await {
            if let Some(v) = extract_json(&t) {
                let x = v.get("x").and_then(|n| n.as_f64());
                let y = v.get("y").and_then(|n| n.as_f64());
                if let (Some(x), Some(y)) = (x, y) {
                    return if x >= 0.0 && y >= 0.0 { Some((x.min(1000.0), y.min(1000.0))) } else { None };
                }
            }
        }
    }
    None
}

/// Hasil berupa JSON:
/// {"type":"pg","letter":"B","x":..,"y":..} | {"type":"essay","text":"..","fx":..,"fy":..} | {"type":"error","msg":".."}
pub async fn inject(cfg: &Config, img: &[u8]) -> String {
    let q = "Gambar ini berisi satu soal. Tentukan jenisnya lalu jawab dengan benar.\n\
Balas HANYA JSON valid tanpa teks lain:\n\
- Pilihan ganda: {\"type\":\"pg\",\"letter\":\"B\"} (letter = huruf opsi yang benar, misalnya A/B/C/D/E)\n\
- Esai atau isian: {\"type\":\"essay\",\"text\":\"jawaban lengkap yang akan diketik\"}\n\
- Jika soal tidak terbaca: {\"type\":\"error\",\"msg\":\"alasan singkat\"}";
    let raw = ensemble_ex(cfg, &[Msg { role: "user".into(), text: q.into() }], Some(img), false).await;

    let v = match extract_json(&raw) {
        Some(v) => v,
        None => return json!({"type": "error", "msg": "Jawaban AI tidak bisa dibaca", "raw": raw}).to_string(),
    };
    let kind = v.get("type").and_then(|t| t.as_str()).unwrap_or("").to_string();
    match kind.as_str() {
        "pg" => {
            let letter = v.get("letter").and_then(|l| l.as_str()).unwrap_or("").trim().to_uppercase();
            if letter.is_empty() {
                return json!({"type": "error", "msg": "Huruf jawaban tidak ditemukan"}).to_string();
            }
            let what = format!(
                "Ini gambar soal pilihan ganda. Tentukan titik tengah untuk mengetuk opsi jawaban berhuruf {} \
(tombol radio/kotak atau teks opsinya).",
                letter
            );
            match locate(cfg, img, &what).await {
                Some((x, y)) => json!({"type": "pg", "letter": letter, "x": x, "y": y}).to_string(),
                None => json!({
                    "type": "error",
                    "msg": format!("Jawaban: {} (posisi opsi tidak ditemukan di area scan, perbesar area scan)", letter)
                })
                .to_string(),
            }
        }
        "essay" => {
            let text = v.get("text").and_then(|t| t.as_str()).unwrap_or("").trim().to_string();
            if text.is_empty() {
                return json!({"type": "error", "msg": "Jawaban esai kosong"}).to_string();
            }
            let field = locate(
                cfg,
                img,
                "Tentukan titik tengah kotak isian jawaban (tempat mengetik esai) pada gambar ini.",
            )
            .await;
            let mut out = json!({"type": "essay", "text": text});
            if let Some((x, y)) = field {
                out["fx"] = json!(x);
                out["fy"] = json!(y);
            }
            out.to_string()
        }
        "error" => {
            let m = v.get("msg").and_then(|t| t.as_str()).unwrap_or("Soal tidak terbaca");
            json!({"type": "error", "msg": m}).to_string()
        }
        _ => json!({"type": "error", "msg": "Jenis soal tidak dikenali", "raw": raw}).to_string(),
    }
}
