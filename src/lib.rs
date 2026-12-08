mod ai;
mod wa;

use ai::{Config, Msg};
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use once_cell::sync::Lazy;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Mutex, RwLock};
use tokio::runtime::Runtime;
use tokio::task::JoinHandle;

static RT: Lazy<Runtime> = Lazy::new(|| {
    tokio::runtime::Builder::new_multi_thread()
        .worker_threads(3)
        .enable_all()
        .build()
        .expect("tokio")
});
static CFG: Lazy<RwLock<Config>> = Lazy::new(|| RwLock::new(Config::default()));
static WA_TASK: Lazy<Mutex<Option<JoinHandle<()>>>> = Lazy::new(|| Mutex::new(None));

pub(crate) fn config() -> Config {
    CFG.read().unwrap().clone()
}

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(String::from).unwrap_or_default()
}

fn out(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_setConfig<'l>(mut env: JNIEnv<'l>, _o: JObject<'l>, json: JString<'l>) {
    let s = jstr(&mut env, &json);
    if let Ok(c) = serde_json::from_str::<Config>(&s) {
        *CFG.write().unwrap() = c;
    }
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_ask<'l>(mut env: JNIEnv<'l>, _o: JObject<'l>, prompt: JString<'l>) -> jstring {
    let p = jstr(&mut env, &prompt);
    let r = catch_unwind(AssertUnwindSafe(|| {
        RT.block_on(ai::ensemble(&config(), &[Msg { role: "user".into(), text: p }], None))
    }))
    .unwrap_or_else(|_| "⚠️ Terjadi error internal.".into());
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_askImage<'l>(mut env: JNIEnv<'l>, _o: JObject<'l>, jpeg: JByteArray<'l>) -> jstring {
    let bytes = env.convert_byte_array(&jpeg).unwrap_or_default();
    let r = catch_unwind(AssertUnwindSafe(|| {
        let q = "Perhatikan gambar yang dilampirkan dengan teliti.\n\
- Jika berisi soal/pertanyaan: baca soalnya lalu jawab dengan benar.\n\
- Jika berisi objek, hewan, tumbuhan, tempat, ilustrasi atau teks biasa: sebutkan apa itu lalu jelaskan secara singkat dan informatif (nama, ciri-ciri, fakta penting).\n\
Kamu BISA melihat gambar ini, jadi jangan bilang tidak bisa. Jawab dalam bahasa Indonesia.".to_string();
        RT.block_on(ai::ensemble(&config(), &[Msg { role: "user".into(), text: q }], Some(&bytes)))
    }))
    .unwrap_or_else(|_| "⚠️ Terjadi error internal.".into());
    out(&mut env, r)
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_startWhatsApp<'l>(mut env: JNIEnv<'l>, _o: JObject<'l>, dir: JString<'l>, phone: JString<'l>) {
    let dir = jstr(&mut env, &dir);
    let phone = jstr(&mut env, &phone);
    let mut slot = WA_TASK.lock().unwrap();
    if let Some(h) = slot.take() {
        h.abort();
    }
    *slot = Some(RT.spawn(async move {
        if let Err(e) = wa::run(dir, phone).await {
            wa::set_status(format!("ERROR:{}", e));
        }
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_stopWhatsApp<'l>(_env: JNIEnv<'l>, _o: JObject<'l>) {
    if let Some(h) = WA_TASK.lock().unwrap().take() {
        h.abort();
    }
    wa::set_status("");
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_waStatus<'l>(mut env: JNIEnv<'l>, _o: JObject<'l>) -> jstring {
    out(&mut env, wa::status())
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_waDebug<'l>(mut env: JNIEnv<'l>, _o: JObject<'l>) -> jstring {
    out(&mut env, wa::debug())
}

#[no_mangle]
pub extern "system" fn Java_com_wabot_ai_Native_askInject<'l>(mut env: JNIEnv<'l>, _o: JObject<'l>, jpeg: JByteArray<'l>) -> jstring {
    let bytes = env.convert_byte_array(&jpeg).unwrap_or_default();
    let r = catch_unwind(AssertUnwindSafe(|| RT.block_on(ai::inject(&config(), &bytes))))
        .unwrap_or_else(|_| "{\"type\":\"error\",\"msg\":\"Terjadi error internal\"}".into());
    out(&mut env, r)
}
