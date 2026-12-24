import { createContext, useContext, useEffect, useMemo, useState } from "react";
import html from "./lib/html.js";
import { getSession, setSession, SESSION_EXPIRED_EVENT } from "./api.js";
import { startLive, stopLive } from "./live.js";

const AuthContext = createContext(null);

const ROLE_PRIORITY = ["ROLE_ADMIN", "ROLE_GARAGE_OWNER", "ROLE_GARAGE_MEMBER", "ROLE_USER"];

export function primaryRole(roles) {
  if (!roles) return null;
  return ROLE_PRIORITY.find((r) => roles.includes(r)) || roles[0] || null;
}

export function homePathForRole(role) {
  if (role === "ROLE_ADMIN") return "/admin";
  if (role === "ROLE_GARAGE_OWNER") return "/owner/garages";
  if (role === "ROLE_GARAGE_MEMBER") return "/technician/jobs";
  return "/customer/home";
}

export function AuthProvider({ children }) {
  const [session, setSessionState] = useState(() => getSession());

  // an API call came back 401: drop the in-memory session too, so the app shows the login page
  useEffect(() => {
    const onExpired = () => setSessionState(null);
    window.addEventListener(SESSION_EXPIRED_EVENT, onExpired);
    return () => window.removeEventListener(SESSION_EXPIRED_EVENT, onExpired);
  }, []);

  // one live-update connection per logged-in session; closed on logout
  useEffect(() => {
    if (!session?.token) return undefined;
    startLive();
    return () => stopLive();
  }, [session?.token]);

  const value = useMemo(
    () => ({
      session,
      login: (s) => {
        setSession(s);
        setSessionState(s);
      },
      logout: () => {
        setSession(null);
        setSessionState(null);
      },
      role: primaryRole(session?.roles),
    }),
    [session]
  );

  return html`<${AuthContext.Provider} value=${value}>${children}<//>`;
}

export function useAuth() {
  return useContext(AuthContext);
}
