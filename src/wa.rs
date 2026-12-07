//! Bot WhatsApp sebagai "perangkat tertaut" di akun sendiri.
//! Bot hanya membalas di chat "Kirim pesan ke diri sendiri".
use crate::ai::{self, Msg};
use once_cell::sync::Lazy;
use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use wacore::proto_helpers::MessageExt;
use wacore::types::events::Event;
use waproto::whatsapp as wa;
use whatsapp_rust::bot::Bot;
use whatsapp_rust::pair_code::PairCodeOptions;
use whatsapp_rust::store::SqliteStore;
use whatsapp_rust::TokioRuntime;
use whatsapp_rust_tokio_transport::TokioWebSocketTransportFactory;
use whatsapp_rust_ureq_http_client::UreqHttpClient;

const MARK: &str = "🤖 ";

static STATUS: Lazy<Mutex<String>> = Lazy::new(|| Mutex::new(String::new()));
static HISTORY: Lazy<Mutex<HashMap<String, Vec<Msg>>>> = Lazy::new(|| Mutex::new(HashMap::new()));

pub fn set_status(s: impl Into<String>) {
    *STATUS.lock().unwrap() = s.into();
}
pub fn status() -> String {
    STATUS.lock().unwrap().clone()
}

static DEBUG: Lazy<Mutex<String>> = Lazy::new(|| Mutex::new(String::new()));
pub fn set_debug(s: impl Into<String>) {
    *DEBUG.lock().unwrap() = s.into();
}
pub fn debug() -> String {
    DEBUG.lock().unwrap().clone()
}

pub async fn run(data_dir: String, phone: String) -> anyhow::Result<()> {
    set_status("STARTING");
    let phone = phone.trim().trim_start_matches('+').to_string();
    let backend = Arc::new(SqliteStore::new(&format!("{}/whatsapp.db", data_dir)).await?);

    let mut builder = Bot::builder()
        .with_backend(backend)
        .with_transport_factory(TokioWebSocketTransportFactory::new())
        .with_http_client(UreqHttpClient::new())
        .with_runtime(TokioRuntime);

    if !phone.is_empty() {
        builder = builder.with_pair_code(PairCodeOptions {
            phone_number: phone.clone(),
            ..Default::default()
        });
    }

    let own = phone.clone();
    let mut bot = builder
        .on_event(move |event, client| {
            let own = own.clone();
            async move {
                match event {
                    Event::PairingQrCode { code, .. } => set_status(format!("QR:{}", code)),
                    Event::PairingCode { code, .. } => set_status(format!("CODE:{}", code)),
                    Event::Connected(_) => set_status("CONNECTED"),
                    Event::Message(msg, info) => {
                        let src = &info.source;
                        let text_opt = msg.text_content().map(|t| t.trim().to_string());
                        set_debug(format!(
                            "chat={:?} | sender={:?} | dariSaya={} | grup={} | adaTeks={}",
                            src.chat, src.sender, src.is_from_me, src.is_group, text_opt.is_some()
                        ));
                        if src.is_group {
                            return;
                        }
                        // hanya chat ke diri sendiri:
                        // (a) chat = nomor sendiri, atau (b) pesan dari saya ke chat yang pengirimnya sama
                        let self_chat = src.chat.user == own
                            || (src.is_from_me && src.chat.user == src.sender.user);
                        if !self_chat {
                            return;
                        }
                        let text = match text_opt {
                            Some(t) => t,
                            None => return,
                        };
                        if text.is_empty() || text.starts_with(MARK.trim()) {
                            return; // abaikan balasan bot sendiri
                        }
                        let key = src.chat.user.clone();
                        let reply = if text == "/reset" {
                            HISTORY.lock().unwrap().remove(&key);
                            "Riwayat percakapan dihapus.".to_string()
                        } else {
                            let mut hist = HISTORY.lock().unwrap().get(&key).cloned().unwrap_or_default();
                            hist.push(Msg { role: "user".into(), text: text.clone() });
                            let cfg = crate::config();
                            let ans = ai::ensemble(&cfg, &hist, None).await;
                            hist.push(Msg { role: "assistant".into(), text: ans.clone() });
                            let skip = hist.len().saturating_sub(8);
                            let hist: Vec<Msg> = hist.into_iter().skip(skip).collect();
                            HISTORY.lock().unwrap().insert(key, hist);
                            ans
                        };
                        let out = wa::Message {
                            conversation: Some(format!("{}{}", MARK, reply)),
                            ..Default::default()
                        };
                        let _ = client.send_message(src.chat.clone(), out).await;
                    }
                    _ => {}
                }
            }
        })
        .build()
        .await?;

    bot.run().await?.await?;
    Ok(())
}
