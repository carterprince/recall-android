//! JNI bridge to `recall-core`: the collection, memory models (RWKV-Instant and
//! FSRS), Anki import and WebDAV sync all run in Rust, exactly as on the
//! desktop. Calls are blocking and return JSON; errors become
//! `RuntimeException`s. Kotlin calls them from a single background thread.

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, anyhow};
use jni::JNIEnv;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring};
use recall_core::collection::{Collection, NextCard, RenderedCard, Settings};
use recall_core::engine::ModelKind;
use recall_core::models;
use recall_core::richtext::{Align, Block};
use recall_core::sync::{self, Dav};
use serde_json::{Value, json};

static COL: Mutex<Option<Collection>> = Mutex::new(None);
static DIR: Mutex<Option<PathBuf>> = Mutex::new(None);
static DAV: Mutex<Option<Arc<Dav>>> = Mutex::new(None);

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn with_col<T>(f: impl FnOnce(&mut Collection) -> Result<T>) -> Result<T> {
    let mut guard = lock(&COL);
    f(guard.as_mut().ok_or_else(|| anyhow!("The collection is not open"))?)
}

fn data_dir() -> Result<PathBuf> {
    lock(&DIR).clone().ok_or_else(|| anyhow!("The collection is not open"))
}

/// Forwards progress text to a Kotlin `Progress`, at most every 100 ms.
struct Progress<'a, 'l> {
    env: &'a mut JNIEnv<'l>,
    callback: &'a JObject<'l>,
    last: Option<Instant>,
}

impl Progress<'_, '_> {
    fn send(&mut self, text: &str, force: bool) {
        if self.callback.is_null() {
            return;
        }
        if !force && self.last.is_some_and(|t| t.elapsed() < Duration::from_millis(100)) {
            return;
        }
        self.last = Some(Instant::now());
        if let Ok(s) = self.env.new_string(text) {
            let _ = self.env.call_method(self.callback, "update", "(Ljava/lang/String;)V", &[JValue::Object(&s)]);
            if self.env.exception_check().unwrap_or(false) {
                let _ = self.env.exception_clear();
            }
            let _ = self.env.delete_local_ref(s);
        }
    }

    fn replay(&mut self, done: usize, total: usize) {
        if total > 0 && done < total {
            self.send(&format!("Replaying review history\n{done} of {total} reviews"), false);
        }
    }
}

/// Run `f`, turning errors and panics into a Java exception.
fn run<'l>(env: &mut JNIEnv<'l>, f: impl FnOnce(&mut JNIEnv<'l>) -> Result<String>) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| f(env))).unwrap_or_else(|p| {
        let msg = p.downcast_ref::<&str>().map(|s| s.to_string()).or_else(|| p.downcast_ref::<String>().cloned());
        Err(anyhow!("Internal error: {}", msg.unwrap_or_else(|| "panic".into())))
    });
    match result.and_then(|s| Ok(env.new_string(s)?)) {
        Ok(s) => s.into_raw(),
        Err(e) => {
            if !env.exception_check().unwrap_or(false) {
                let _ = env.throw_new("java/lang/RuntimeException", format!("{e:#}"));
            }
            std::ptr::null_mut()
        }
    }
}

fn string(env: &mut JNIEnv, s: &JString) -> Result<String> {
    Ok(env.get_string(s)?.into())
}

// ------------------------------------------------------------------ JSON

fn align(a: Align) -> &'static str {
    match a {
        Align::Start => "start",
        Align::Center => "center",
        Align::End => "end",
    }
}

fn blocks(bs: &[Block]) -> Value {
    Value::Array(
        bs.iter()
            .map(|b| match b {
                Block::Text { markup, align: a } => json!({"type": "text", "markup": markup, "align": align(*a)}),
                Block::Image { file, align: a } => json!({"type": "image", "file": file, "align": align(*a)}),
                Block::Audio { file } => json!({"type": "audio", "file": file}),
                Block::Rule => json!({"type": "rule"}),
                Block::Table { rows } => json!({"type": "table", "rows": rows}),
                Block::Hint { label, blocks: inner } => json!({"type": "hint", "label": label, "blocks": blocks(inner)}),
            })
            .collect(),
    )
}

fn card_json(card: &RenderedCard, recall: Option<f32>, in_progress: Option<usize>) -> Value {
    json!({
        "cardId": card.card_id,
        "deckName": card.deck_name,
        "question": blocks(&card.question),
        "answer": blocks(&card.answer),
        "questionSounds": card.question_sounds,
        "answerSounds": card.answer_sounds,
        "fontPx": card.font_px,
        "recall": recall,
        "inProgress": in_progress,
    })
}

fn next_json(c: &Collection, deck: jlong) -> Result<String> {
    let deck = (deck != 0).then_some(deck);
    Ok(match c.next_card(deck)? {
        Some(NextCard { card_id, recall, in_progress }) => card_json(&c.render(card_id)?, recall, Some(in_progress)),
        None => Value::Null,
    }
    .to_string())
}

fn settings_json(s: &Settings) -> Value {
    json!({
        "targetRecall": s.target_recall,
        "inProgress": s.in_progress,
        "newPerDay": s.new_per_day,
        "restAnswered": s.rest_answered,
    })
}

fn home_json(c: &Collection) -> Result<String> {
    let decks: Vec<Value> = c
        .deck_overview()?
        .into_iter()
        .map(|d| {
            json!({
                "id": d.id, "name": d.name, "depth": d.depth, "cards": d.cards, "new": d.new,
                "belowTarget": d.below_target, "meanRecall": d.mean_recall, "inStudyAll": d.in_study_all,
            })
        })
        .collect();
    Ok(json!({
        "decks": decks,
        "rwkv": c.model_kind() == ModelKind::Rwkv,
        "modelError": c.model_error,
        "settings": settings_json(&c.settings),
        "reviews": c.reviews_in_history(),
    })
    .to_string())
}

// ------------------------------------------------------------------ collection

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_open<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dir: JString<'l>,
    progress: JObject<'l>,
) -> jstring {
    run(&mut env, |env| {
        let dir = PathBuf::from(string(env, &dir)?);
        let mut p = Progress { env, callback: &progress, last: None };
        if let Some(c) = lock(&COL).as_ref().filter(|c| c.dir == dir) {
            return home_json(c);
        }
        let col = Collection::open(&dir, |d, t| p.replay(d, t))?;
        let out = home_json(&col)?;
        *lock(&DIR) = Some(dir);
        *lock(&COL) = Some(col);
        Ok(out)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_home<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    run(&mut env, |_| with_col(|c| home_json(c)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_next<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, deck: jlong) -> jstring {
    run(&mut env, |_| with_col(|c| next_json(c, deck)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_answer<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    card: jlong,
    ease: jint,
    duration_ms: jlong,
    deck: jlong,
) -> jstring {
    run(&mut env, |_| {
        with_col(|c| {
            c.answer(card, ease.clamp(1, 4) as u8, duration_ms)?;
            next_json(c, deck)
        })
    })
}

/// Undo the last answer; returns its card (shown again) or null.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_undo<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    run(&mut env, |_| {
        with_col(|c| {
            Ok(match c.undo()? {
                Some(id) => card_json(&c.render(id)?, None, None),
                None => Value::Null,
            }
            .to_string())
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_canUndo<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jboolean {
    lock(&COL).as_ref().is_some_and(|c| c.can_undo()) as jboolean
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_suspend<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    card: jlong,
    deck: jlong,
) -> jstring {
    run(&mut env, |_| {
        with_col(|c| {
            c.db.set_suspended(card, true)?;
            next_json(c, deck)
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_setInStudyAll<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    deck: jlong,
    include: jboolean,
) -> jstring {
    run(&mut env, |_| {
        with_col(|c| {
            c.set_in_study_all(deck, include != 0)?;
            home_json(c)
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_deleteDeck<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    deck: jlong,
    progress: JObject<'l>,
) -> jstring {
    run(&mut env, |env| {
        let mut p = Progress { env, callback: &progress, last: None };
        with_col(|c| {
            c.db.delete_deck(deck)?;
            c.rebuild(|d, t| p.replay(d, t))?;
            home_json(c)
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_importPackage<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
    progress: JObject<'l>,
) -> jstring {
    run(&mut env, |env| {
        let path = PathBuf::from(string(env, &path)?);
        let mut p = Progress { env, callback: &progress, last: None };
        with_col(|c| {
            let s = c.import(&path, |m| p.send(&format!("{m}…"), true))?;
            c.rebuild(|d, t| p.replay(d, t))?;
            Ok(json!({"notes": s.notes, "cards": s.cards, "reviews": s.reviews, "media": s.media}).to_string())
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_saveSettings<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    settings: JString<'l>,
) -> jstring {
    run(&mut env, |env| {
        let v: Value = serde_json::from_str(&string(env, &settings)?)?;
        let s = Settings {
            target_recall: v["targetRecall"].as_f64().context("targetRecall")? as f32,
            in_progress: v["inProgress"].as_u64().context("inProgress")? as u32,
            new_per_day: v["newPerDay"].as_u64().map(|n| n as u32),
            rest_answered: v["restAnswered"].as_bool().unwrap_or(true),
        };
        with_col(|c| {
            c.save_settings(s)?;
            Ok(settings_json(&c.settings).to_string())
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_exportBackup<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dest: JString<'l>,
) -> jstring {
    run(&mut env, |env| {
        let dest = PathBuf::from(string(env, &dest)?);
        with_col(|c| c.export_backup(&dest))?;
        Ok(String::new())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_saveCache<'l>(_: JNIEnv<'l>, _: JClass<'l>) {
    // Never block the UI thread on a running operation.
    if let Ok(guard) = COL.try_lock() {
        if let Some(c) = guard.as_ref() {
            c.save_cache();
        }
    }
}

// ------------------------------------------------------------------ memory model

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_downloadModel<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    progress: JObject<'l>,
) -> jstring {
    run(&mut env, |env| {
        let dir = data_dir()?;
        let mut p = Progress { env, callback: &progress, last: None };
        models::download(&dir, |f| p.send(&format!("Downloading RWKV-Instant… {:.0}%", f * 100.0), false))?;
        p.send("Loading memory model…", true);
        with_col(|c| {
            c.rebuild(|d, t| p.replay(d, t))?;
            home_json(c)
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_removeModel<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    progress: JObject<'l>,
) -> jstring {
    run(&mut env, |env| {
        let dir = data_dir()?;
        let mut p = Progress { env, callback: &progress, last: None };
        models::remove(&dir)?;
        with_col(|c| {
            c.rebuild(|d, t| p.replay(d, t))?;
            home_json(c)
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_modelPage<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    run(&mut env, |_| Ok(models::PACKAGE_PAGE.to_owned()))
}

// ------------------------------------------------------------------ sync

fn base_path(dir: &Path) -> PathBuf {
    dir.join("sync-base.json.zst")
}

/// The saved server and username, as `{url, username}`, or null.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_syncAccount<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    run(&mut env, |_| {
        with_col(|c| {
            Ok(match (c.db.get_config("sync_url")?, c.db.get_config("sync_username")?) {
                (Some(url), Some(username)) => json!({"url": url, "username": username}),
                _ => Value::Null,
            }
            .to_string())
        })
    })
}

/// Check the server and save it; returns the normalized `{url, username}`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_syncConnect<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    url: JString<'l>,
    username: JString<'l>,
    password: JString<'l>,
) -> jstring {
    run(&mut env, |env| {
        let (url, username, password) = (string(env, &url)?, string(env, &username)?, string(env, &password)?);
        let dav = Dav::connect(&url, username.trim(), &password)?;
        let out = json!({"url": dav.url, "username": dav.username}).to_string();
        with_col(|c| {
            c.db.set_config("sync_url", &dav.url)?;
            c.db.set_config("sync_username", &dav.username)
        })?;
        *lock(&DAV) = Some(Arc::new(dav));
        Ok(out)
    })
}

/// Reconnect with saved credentials (no network access).
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_syncRestore<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    url: JString<'l>,
    username: JString<'l>,
    password: JString<'l>,
) -> jstring {
    run(&mut env, |env| {
        let (url, username, password) = (string(env, &url)?, string(env, &username)?, string(env, &password)?);
        *lock(&DAV) = Some(Arc::new(Dav::new(&url, &username, &password)?));
        Ok(String::new())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_syncDisconnect<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jstring {
    run(&mut env, |_| {
        *lock(&DAV) = None;
        sync::forget_base(&base_path(&data_dir()?));
        with_col(|c| {
            c.db.conn.execute("DELETE FROM config WHERE key IN ('sync_url', 'sync_username')", [])?;
            Ok(String::new())
        })
    })
}

/// One sync pass. Returns `{changed, raced, uploaded, downloaded}`; `raced`
/// means answers arrived during the pass and another pass should follow.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_recall_core_Native_syncRun<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    progress: JObject<'l>,
) -> jstring {
    run(&mut env, |env| {
        let dav = lock(&DAV).clone().ok_or_else(|| anyhow!("Sync is not connected"))?;
        let dir = data_dir()?;
        let mut p = Progress { env, callback: &progress, last: None };
        let snapshot = with_col(|c| c.sync_snapshot())?;
        // The collection stays unlocked while talking to the server, so
        // studying continues; answers given meanwhile are merged in below.
        let outcome = sync::cycle(&dav, &snapshot, &base_path(&dir), &dir.join("media"), |m| p.send(m, true))?;
        let merged = outcome.merged;
        let (changed, raced) = with_col(|c| {
            let current = c.sync_snapshot()?;
            let raced = current != snapshot;
            let next = if raced { sync::merge(Some(&snapshot), &current, &merged) } else { merged };
            Ok((c.apply_sync(&next)?, raced))
        })?;
        Ok(json!({
            "changed": changed || outcome.downloaded_media > 0,
            "raced": raced,
            "uploaded": outcome.uploaded_media,
            "downloaded": outcome.downloaded_media,
        })
        .to_string())
    })
}
