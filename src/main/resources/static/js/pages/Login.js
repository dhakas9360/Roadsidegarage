import { APP_NAME } from "../lib/brand.js";
import { useState } from "react";
import html from "../lib/html.js";
import Button from "../components/Button.js";
import Icon from "../components/Icon.js";
import RoadScene from "../components/RoadScene.js";
import { Alert } from "../components/Layout.js";
import { api, consumeSessionExpiredFlag } from "../api.js";
import { useAuth, homePathForRole, primaryRole } from "../auth.js";
import { navigate, Link } from "../router.js";

/** Front page frame for logging in and signing up: always light, whatever theme the app is set to. */
export function AuthShell({ title, subtitle, children, footer }) {
  return html`
    <div className="auth light-zone">
      <section className="auth-hero">
        <div className="auth-brand"><span className="brand-mark"><${Icon} name="wrench" size=${18} strokeWidth=${2.4} /></span>${APP_NAME}</div>
        <div className="auth-pitch">
          <h1><span>Gaadi ruki?</span> <span>Mech lo.</span></h1>
          <p>Find a garage nearby, see the price first, and watch your mechanic drive to you.</p>
        </div>
        <${RoadScene} />
      </section>
      <section className="auth-panel">
        <div className="auth-form">
          <h2 className="auth-title">${title}</h2>
          <p className="auth-sub">${subtitle}</p>
          ${children}
          ${footer}
          <div className="auth-footer">${APP_NAME} · Created by <a href="mailto:dhakaankit357@gmail.com">Ankit Dhaka</a></div>
        </div>
      </section>
    </div>
  `;
}

export default function Login() {
  const { login } = useAuth();
  const [form, setForm] = useState({ username: "", password: "" });
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState(null);
  const [loading, setLoading] = useState(false);
  const [expired] = useState(() => consumeSessionExpiredFlag());

  const set = (key) => (e) => setForm({ ...form, [key]: e.target.value });

  const submit = async (e) => {
    e.preventDefault();
    setError(null);
    setLoading(true);
    try {
      const session = await api.post("/auth/login", { username: form.username.trim(), password: form.password });
      login(session);
      navigate(homePathForRole(primaryRole(session.roles)));
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  };

  return html`
    <${AuthShell}
      title="Welcome back"
      subtitle="Log in to get help or manage your jobs."
      footer=${html`<div className="auth-switch">New to ${APP_NAME}? <${Link} to="/register" className="link-plain">Create an account<//></div>`}
    >
      ${expired && !error && html`<${Alert} tone=${expired.includes("disabled") ? "warning" : "info"}>${expired}<//>`}
      <${Alert} onClose=${() => setError(null)}>${error}<//>
      <form onSubmit=${submit}>
        <div className="field field-icon">
          <label htmlFor="login-user">Username</label>
          <span className="field-icon-glyph"><${Icon} name="user" size=${17} /></span>
          <input id="login-user" required autoComplete="username" autoFocus value=${form.username} onChange=${set("username")} placeholder="Your username" />
        </div>
        <div className="field field-icon">
          <label htmlFor="login-pass">Password</label>
          <span className="field-icon-glyph"><${Icon} name="lock" size=${17} /></span>
          <input
            id="login-pass"
            required
            autoComplete="current-password"
            type=${showPassword ? "text" : "password"}
            value=${form.password}
            onChange=${set("password")}
            placeholder="Your password"
            style=${{ paddingRight: 64 }}
          />
          <button type="button" className="btn btn-ghost btn-sm" style=${{ position: "absolute", right: 5, bottom: 5 }} onClick=${() => setShowPassword((v) => !v)}>
            ${showPassword ? "Hide" : "Show"}
          </button>
        </div>
        <${Button} type="submit" size="lg" loading=${loading} iconRight="chevron">Log in<//>
      </form>
    <//>
  `;
}
