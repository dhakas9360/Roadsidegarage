const TOKEN_KEY = "roadfix.session";

export function getSession() {
  try {
    return JSON.parse(localStorage.getItem(TOKEN_KEY));
  } catch {
    return null;
  }
}

export function setSession(session) {
  if (session) localStorage.setItem(TOKEN_KEY, JSON.stringify(session));
  else localStorage.removeItem(TOKEN_KEY);
}

export const SESSION_EXPIRED_EVENT = "rf:session-expired";
const EXPIRED_FLAG = "roadfix.sessionExpired";

/**
 * Forget the login everywhere: storage, the React auth state (via an event), and the route.
 * reason: the server's explanation (e.g. "This account has been disabled..."), shown on the login page.
 */
export function expireSession(reason) {
  const hadSession = Boolean(getSession());
  setSession(null);
  if (hadSession) {
    try {
      sessionStorage.setItem(EXPIRED_FLAG, reason || "1");
    } catch {}
  }
  window.dispatchEvent(new Event(SESSION_EXPIRED_EVENT));
  window.location.hash = "#/login";
}

/** Once after an expiry: why the user is back on the login page (a message), or null. */
export function consumeSessionExpiredFlag() {
  try {
    const v = sessionStorage.getItem(EXPIRED_FLAG);
    sessionStorage.removeItem(EXPIRED_FLAG);
    if (!v) return null;
    return v === "1" ? "Your session expired. Please log in again." : v;
  } catch {
    return null;
  }
}

/** The server's specific explanation in a 401 response ({error: "..."}), if it gave one. */
export async function authErrorReason(res) {
  try {
    const body = await res.clone().json();
    return body?.error && body.error !== "Authentication required" ? body.error : null;
  } catch {
    return null;
  }
}

class ApiError extends Error {
  constructor(message, status) {
    super(message);
    this.status = status;
  }
}

async function request(method, path, body, asPage = false) {
  const session = getSession();
  const headers = { "Content-Type": "application/json" };
  if (session?.token) headers.Authorization = `Bearer ${session.token}`;

  let res;
  try {
    res = await fetch(path, {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new ApiError("Can't reach the server. Check your connection and try again.", 0);
  }

  if (res.status === 401 && !path.startsWith("/auth/")) {
    // tell AuthProvider too: clearing storage alone left the app "logged in" in memory,
    // so /login rendered a blank page until a manual reload
    const reason = await authErrorReason(res);
    expireSession(reason);
    throw new ApiError(reason || "Session expired, please log in again", 401);
  }

  const text = await res.text();
  let data = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = text; // some endpoints (e.g. /auth/register) respond with a plain-text body
    }
  }

  if (!res.ok) {
    // backend sends {error: "..."}, a plain string, or a {field: message} map for validation failures
    const fieldErrors =
      data && typeof data === "object" && !data.error ? Object.values(data).filter((v) => typeof v === "string") : [];
    const message =
      data?.error ||
      (typeof data === "string" ? data : null) ||
      (fieldErrors.length ? fieldErrors.join(" · ") : null) ||
      (res.status >= 500 ? "Server error — please try again in a moment." : "Something went wrong");
    throw new ApiError(message, res.status);
  }
  if (asPage) return { items: data || [], hasMore: res.headers.get("X-Has-More") === "true" };
  return data;
}

export const api = {
  get: (path) => request("GET", path),
  /** a list that comes in pages: { items, hasMore } (see lib/usePages.js) */
  getPage: (path) => request("GET", path, undefined, true),
  post: (path, body) => request("POST", path, body),
  patch: (path, body) => request("PATCH", path, body),
  put: (path, body) => request("PUT", path, body),
  del: (path) => request("DELETE", path),
};
