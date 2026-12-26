//! Android JNI 直连导出层（仅在 `target_os = "android"` 下编译）。
//! 对应 Kotlin 类：`io.github.ryanwang2333.rw_player.proxy.CoreProxyNative`。

use crate::{
    proxy_diagnostics_json, proxy_health_json, proxy_is_running, proxy_port,
    proxy_register_media_json, proxy_reset_network, proxy_start_json, proxy_status_json,
    proxy_stop,
};
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

fn to_jstring(env: &mut JNIEnv<'_>, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn read_jstring(env: &mut JNIEnv<'_>, input: &JString<'_>) -> String {
    if input.is_null() {
        return String::new();
    }
    env.get_string(input)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeStart(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    config_json: JString<'_>,
) -> jstring {
    let cfg = read_jstring(&mut env, &config_json);
    let resp = proxy_start_json(&cfg);
    to_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeStop(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    proxy_stop();
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeIsRunning(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jboolean {
    if proxy_is_running() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeGetPort(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    proxy_port() as jint
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeGetStatusJson(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    let resp = proxy_status_json();
    to_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeGetDiagnosticsJson(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    let resp = proxy_diagnostics_json();
    to_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeHealthCheckJson(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    let resp = proxy_health_json();
    to_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeRegisterMediaJson(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    meta_json: JString<'_>,
) -> jstring {
    let raw = read_jstring(&mut env, &meta_json);
    let resp = proxy_register_media_json(&raw);
    to_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_io_github_ryanwang2333_rw_1player_proxy_CoreProxyNative_nativeResetNetwork(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    proxy_reset_network();
}
