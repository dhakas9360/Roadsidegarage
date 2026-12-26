import { useEffect, useState } from "react";
import html from "../../../lib/html.js";
import Button from "../../../components/Button.js";
import { Alert } from "../../../components/Layout.js";
import { RatingStars } from "../../../components/RatingStars.js";
import { SkeletonList, EmptyState } from "../../../components/Spinner.js";
import { api } from "../../../api.js";
import { useLive } from "../../../live.js";

export default function TechniciansTab({ garageId, onChange }) {
  const [members, setMembers] = useState([]);
  const [available, setAvailable] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [saving, setSaving] = useState(false);
  const [selected, setSelected] = useState("");
  const [busyId, setBusyId] = useState(null); // request being answered
  const [notice, setNotice] = useState(null);

  const load = () =>
    Promise.all([api.get(`/api/garage-members/garage/${garageId}`), api.get("/api/garage-members/available-technicians")])
      .then(([m, a]) => {
        setMembers(m.sort((x, y) => Number(y.available) - Number(x.available) || (y.rating || 0) - (x.rating || 0)));
        setAvailable(a);
        setSelected(a[0]?.id || "");
      })
      .catch((err) => setError(err.message))
      .finally(() => setLoading(false));

  useEffect(() => {
    load();
  }, [garageId]);

  // a request to join arrives with a notification
  useLive(["notification"], () => load());

  const answer = async (m, approve) => {
    setBusyId(m.id);
    setError(null);
    try {
      await (approve ? api.patch(`/api/garage-members/${m.id}/approve`) : api.del(`/api/garage-members/${m.id}`));
      setNotice(approve ? `${m.username} is on your team and can get jobs now.` : `${m.username}'s request was declined.`);
      onChange?.();
    } catch (err) {
      setError(err.message);
    } finally {
      setBusyId(null);
    }
    await load();
  };

  const setTowDriver = async (m) => {
    setBusyId(m.id);
    setError(null);
    try {
      await api.patch(`/api/garage-members/${m.id}/tow-driver?canTow=${!m.canTow}`);
      onChange?.();
    } catch (err) {
      setError(err.message);
    }
    await load();
    setBusyId(null);
  };

  const addTechnician = async (e) => {
    e.preventDefault();
    if (!selected) return;
    setSaving(true);
    setError(null);
    try {
      await api.post("/api/garage-members", { garageId: Number(garageId), userId: Number(selected) });
      await load();
      onChange?.();
    } catch (err) {
      setError(err.message);
    } finally {
      setSaving(false);
    }
  };

  const requests = members.filter((m) => !m.approved);
  const team = members.filter((m) => m.approved);

  if (loading) return html`<${SkeletonList} count=${2} />`;

  return html`
    <${Alert} onClose=${() => setError(null)}>${error}<//>
    <${Alert} tone="success" onClose=${() => setNotice(null)}>${notice}<//>

    ${requests.length > 0 &&
    html`
      <div className="section-title">Asking to join · ${requests.length}</div>
      ${requests.map(
        (m) => html`
          <div key=${m.id} className="card fade-in">
            <div className="person">
              <div className="person-avatar">${(m.username || "?").charAt(0).toUpperCase()}</div>
              <div style=${{ minWidth: 0, flex: 1 }}>
                <p className="card-title">${m.username || `Technician #${m.userId}`}</p>
                <p className="card-sub">Only approve people you know: they'll see your customers' names, phone numbers and locations.</p>
              </div>
            </div>
            <div className="card-footer">
              ${m.phone ? html`<a className="btn btn-outline btn-sm" href=${`tel:${m.phone}`}>Call ${m.phone}</a>` : html`<span></span>`}
              <div className="card-actions">
                <${Button} size="sm" variant="ghost" disabled=${busyId !== null} onClick=${() => answer(m, false)}>Decline<//>
                <${Button} size="sm" icon="check" loading=${busyId === m.id} disabled=${busyId !== null} onClick=${() => answer(m, true)}>Approve<//>
              </div>
            </div>
          </div>
        `
      )}
    `}

    ${available.length > 0 &&
    html`
      <form className="card" onSubmit=${addTechnician}>
        <div className="card-title">Add a technician</div>
        <p className="card-sub" style=${{ marginBottom: 12 }}>Technician accounts that haven't joined a garage yet.</p>
        <div className="input-row">
          <select className="input" aria-label="Technician" value=${selected} onChange=${(e) => setSelected(e.target.value)}>
            ${available.map((u) => html`<option key=${u.id} value=${u.id}>${u.username}</option>`)}
          </select>
          <${Button} type="submit" size="sm" icon="plus" loading=${saving}>Add<//>
        </div>
      </form>
    `}

    ${team.length === 0
      ? html`<div className="card"><${EmptyState} icon="users" title="No technicians yet" subtitle="Technicians can ask to join from their app and show up here for you to approve, or you can add them yourself." /></div>`
      : html`
          <div className="section-title">Team · ${team.length}</div>
          ${team.map(
            (m) => html`
              <div key=${m.id} className="card">
                <div className="person">
                  <div className="person-avatar">${(m.username || "?").charAt(0).toUpperCase()}</div>
                  <div style=${{ minWidth: 0, flex: 1 }}>
                    <p className="card-title">${m.username || `Technician #${m.userId}`}</p>
                    <p className="card-sub"><span className=${`online-dot ${m.available ? "on" : ""}`}></span>${m.available ? "Online" : "Offline"} · ${m.activeJobs || 0} active job${m.activeJobs === 1 ? "" : "s"}</p>
                  </div>
                  ${m.phone && html`<a className="btn btn-outline btn-sm" href=${`tel:${m.phone}`} aria-label=${`Call ${m.username}`}>Call</a>`}
                </div>
                <div className="card-footer">
                  <${RatingStars} value=${m.rating} count=${m.ratingCount || 0} />
                  <div className="tow-driver">
                    <span id=${`tow-driver-${m.id}`}>Drives the tow truck</span>
                    <button type="button" className="switch" role="switch" aria-checked=${m.canTow} aria-labelledby=${`tow-driver-${m.id}`} disabled=${busyId === m.id} onClick=${() => setTowDriver(m)}>
                      <span className="switch-track"></span><span className="switch-thumb"></span>
                    </button>
                  </div>
                </div>
              </div>
            `
          )}
        `}
  `;
}
