import { useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import Button, { ConfirmButton } from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import { SkeletonList, EmptyState } from "../../components/Spinner.js";
import { api } from "../../api.js";
import { useAuth } from "../../auth.js";
import { useRoute, navigate } from "../../router.js";
import { timeAgo } from "../../lib/format.js";
import usePages from "../../lib/usePages.js";
import useDebounced from "../../lib/useDebounced.js";
import LoadMore from "../../components/LoadMore.js";

const ROLES = [
  { key: "", label: "All" },
  { key: "ROLE_USER", label: "Customers" },
  { key: "ROLE_GARAGE_OWNER", label: "Owners" },
  { key: "ROLE_GARAGE_MEMBER", label: "Technicians" },
  { key: "ROLE_ADMIN", label: "Admins" },
];
const ROLE_LABEL = { ROLE_USER: "Customer", ROLE_GARAGE_OWNER: "Owner", ROLE_GARAGE_MEMBER: "Technician", ROLE_ADMIN: "Admin" };

export default function AdminUsers() {
  const { session } = useAuth();
  const { params } = useRoute();
  const role = params.get("role") || "";
  const onlyDisabled = params.get("status") === "disabled";
  const [query, setQuery] = useState("");
  const search = useDebounced(query.trim());
  const pages = usePages(
    `/api/admin/users?${new URLSearchParams({ ...(role && { role }), ...(onlyDisabled && { enabled: "false" }), ...(search && { q: search }) })}`,
    { size: 50 }
  );
  const { items: users, loading, error, setError, update: setUsers } = pages;
  const [notice, setNotice] = useState(null);
  const [busy, setBusy] = useState(null);

  const shown = users.filter((u) => !onlyDisabled || !u.enabled); // one just re-enabled leaves the "Disabled" list

  const setEnabled = async (u, enabled) => {
    setBusy(u.id);
    setError(null);
    try {
      const updated = await api.patch(`/api/admin/users/${u.id}/enabled`, { enabled });
      setUsers((list) => list.map((x) => (x.id === u.id ? updated : x)));
      setNotice(enabled ? `${u.username} can sign in again.` : `${u.username} is disabled and was signed out.`);
    } catch (err) {
      setError(err.message);
    } finally {
      setBusy(null);
    }
  };

  const setFilter = (key) => navigate(`/admin/users${key ? `?role=${key}` : ""}`);

  return html`
    <${Layout} title="Users" subtitle=${loading ? undefined : `${shown.length}${pages.hasMore ? "+" : ""} shown`}>
      <div className="field field-icon" style=${{ marginBottom: 12 }}>
        <span className="field-icon-glyph"><${Icon} name="search" size=${17} /></span>
        <input aria-label="Search users" value=${query} onInput=${(e) => setQuery(e.target.value)} placeholder="Search name, email or phone" />
      </div>
      <div className="chips" role="tablist" aria-label="Filter by role">
        ${ROLES.map(
          (r) => html`<button key=${r.key} type="button" role="tab" aria-selected=${!onlyDisabled && role === r.key} className=${`chip ${!onlyDisabled && role === r.key ? "active" : ""}`} onClick=${() => setFilter(r.key)}>${r.label}</button>`
        )}
        <button type="button" role="tab" aria-selected=${onlyDisabled} className=${`chip ${onlyDisabled ? "active" : ""}`} onClick=${() => navigate("/admin/users?status=disabled")}>Disabled</button>
      </div>

      <${Alert} onClose=${() => setError(null)}>${error}<//>
      <${Alert} tone="success" onClose=${() => setNotice(null)}>${notice}<//>
      ${loading && html`<${SkeletonList} count=${4} />`}
      ${!loading && !error && shown.length === 0 && html`<div className="card"><${EmptyState} icon="users" title="No matching accounts" subtitle=${query ? "Try a different search." : "Nothing in this group yet."} /></div>`}

      ${shown.map((u) => {
        const self = u.username === session?.username;
        return html`
          <div key=${u.id} className=${`card fade-in ${u.enabled ? "" : "card-muted"}`}>
            <div className="person">
              <div className="person-avatar">${u.username.charAt(0).toUpperCase()}</div>
              <div style=${{ minWidth: 0, flex: 1 }}>
                <p className="card-title">${u.username}${self ? html` <span className="muted">(you)</span>` : null}</p>
                <p className="card-sub ellipsis">${u.email}</p>
              </div>
              ${!u.enabled && html`<span className="badge badge-CANCELLED"><${Icon} name="ban" size=${12} /> Disabled</span>`}
            </div>
            <div className="badge-row">
              ${u.roles.map((r) => html`<span key=${r} className=${`badge ${r === "ROLE_ADMIN" ? "badge-accent" : "badge-neutral"}`}>${ROLE_LABEL[r] || r}</span>`)}
            </div>
            ${u.detail && html`<p className="muted" style=${{ marginTop: 8 }}>${u.detail}</p>`}
            <div className="card-footer">
              <span className="muted">
                <${Icon} name="phone" size=${13} className="inline-icon" /> ${u.phone}
                <br />
                Joined ${u.createdAt ? timeAgo(u.createdAt) : "before tracking began"} · ${u.lastLoginAt ? `last seen ${timeAgo(u.lastLoginAt)}` : "no sign-in recorded"}
              </span>
              ${!self &&
              (u.enabled
                ? html`<${ConfirmButton} size="sm" variant="danger" icon="ban" loading=${busy === u.id} confirmLabel="Tap to disable" onConfirm=${() => setEnabled(u, false)}>Disable<//>`
                : html`<${Button} size="sm" variant="secondary" icon="check" loading=${busy === u.id} onClick=${() => setEnabled(u, true)}>Enable<//>`)}
            </div>
          </div>
        `;
      })}
      <${LoadMore} pages=${pages} />
    <//>
  `;
}
