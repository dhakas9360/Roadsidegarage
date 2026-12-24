// Live updates from the server (Server-Sent Events on /api/stream).
//
// EventSource can't send an Authorization header, so the stream is read with fetch() and parsed
// here; the JWT never goes into a URL. Each event is re-broadcast as a window "rf:live"
// CustomEvent ({type, data}) that components subscribe to with useLive(). Events only say
// *what* changed; components re-fetch through the normal API to get the data.

import { useEffect, useRef, useState } from "react";
import { getSession, expireSession, authErrorReason } from "./api.js";

let controller = null;
let retryDelay = 1000;
let retryTimer = null;
let connected = false;
const statusListeners = new Set();

function setConnected(value) {
  if (connected === value) return;
  connected = value;
  statusListeners.forEach((fn) => fn(value));
}

function emit(type, data) {
  window.dispatchEvent(new CustomEvent("rf:live", { detail: { type, data } }));
}

function parseBlock(block) {
  let type = "message";
  const dataLines = [];
  for (const line of block.split("\n")) {
    if (line.startsWith(":")) continue; // heartbeat comment
    if (line.startsWith("event:")) type = line.slice(6).trim();
    else if (line.startsWith("data:")) dataLines.push(line.slice(5).trimStart());
  }
  if (!dataLines.length) return null;
  let data = dataLines.join("\n");
  try {
    data = JSON.parse(data);
  } catch {}
  return { type, data };
}

async function connect() {
  const session = getSession();
  if (!session?.token) return;
  controller = new AbortController();
  const myController = controller;
  try {
    const res = await fetch("/api/stream", {
      headers: { Authorization: `Bearer ${session.token}`, Accept: "text/event-stream" },
      signal: myController.signal,
    });
    if (res.status === 401 || res.status === 403) {
      const reason = await authErrorReason(res);
      stopLive();
      expireSession(reason); // token expired, account gone or disabled: back to the login page
      return;
    }
    if (!res.ok || !res.body) throw new Error(`stream ${res.status}`);

    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, "\n");
      let idx;
      while ((idx = buffer.indexOf("\n\n")) >= 0) {
        const evt = parseBlock(buffer.slice(0, idx));
        buffer = buffer.slice(idx + 2);
        if (!evt) continue;
        if (evt.type === "ready") {
          setConnected(true);
          retryDelay = 1000;
        }
        emit(evt.type, evt.data);
      }
    }
  } catch (err) {
    if (myController.signal.aborted) return; // stopped on purpose
  }
  if (controller !== myController) return;
  // stream ended (server restart, timeout, network): reconnect with backoff, then catch up
  setConnected(false);
  retryTimer = setTimeout(() => {
    emit("reconnected", {});
    connect();
  }, retryDelay);
  retryDelay = Math.min(retryDelay * 2, 30000);
}

export function startLive() {
  if (controller) return;
  retryDelay = 1000;
  connect();
}

export function stopLive() {
  clearTimeout(retryTimer);
  const c = controller;
  controller = null;
  c?.abort();
  setConnected(false);
}

/**
 * Run `handler(data, type)` whenever one of `types` arrives. A "reconnected" event is always
 * delivered too, so screens can catch up on anything missed while the connection was down.
 */
export function useLive(types, handler) {
  const ref = useRef(handler);
  ref.current = handler;
  const key = types.join(",");
  useEffect(() => {
    const wanted = new Set([...types, "reconnected"]);
    const onEvent = (e) => {
      if (wanted.has(e.detail.type)) ref.current(e.detail.data, e.detail.type);
    };
    window.addEventListener("rf:live", onEvent);
    return () => window.removeEventListener("rf:live", onEvent);
  }, [key]);
}

/** true while the live stream is connected (for a small "Live" indicator). */
export function useLiveConnected() {
  const [value, setValue] = useState(connected);
  useEffect(() => {
    statusListeners.add(setValue);
    setValue(connected);
    return () => statusListeners.delete(setValue);
  }, []);
  return value;
}
