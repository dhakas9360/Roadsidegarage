import { useEffect, useRef, useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import Button, { ConfirmButton } from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import StatusBadge from "../../components/StatusBadge.js";
import { RatingStars } from "../../components/RatingStars.js";
import { SkeletonList, EmptyState } from "../../components/Spinner.js";
import { api } from "../../api.js";
import DriverTow from "./DriverTow.js";
import { ACTIVE_STATUSES, humanize, isTrackable, jobTitle, priceText, friendlyDate, mapsLink, poll } from "../../lib/format.js";
import { useLive } from "../../live.js";
import useLocationSharing from "../../lib/useLocationSharing.js";
import usePages from "../../lib/usePages.js";
import useDebounced from "../../lib/useDebounced.js";
import LoadMore from "../../components/LoadMore.js";

export default function MyJobs() {
  const [profile, setProfile] = useState(null);
  const pages = usePages(profile ? "/api/jobs/assigned" : null, { isPaged: (j) => !ACTIVE_STATUSES.has(j.status) });
  const jobs = pages.items;
  const [completedCount, setCompletedCount] = useState(0);
  const [garageQuery, setGarageQuery] = useState("");
  const garageSearch = useDebounced(garageQuery.trim());
  const [garages, setGarages] = useState(null); // to join: { items, hasMore }
  const [profileLoading, setProfileLoading] = useState(true);
  const loading = profileLoading || pages.loading;
  const [error, setError] = useState(null);
  const [busyId, setBusyId] = useState(null);
  const [joiningId, setJoiningId] = useState(null);
  const [togglingAvail, setTogglingAvail] = useState(false);
  const [showDone, setShowDone] = useState(false);

  const loadProfile = () =>
    api
      .get("/api/garage-members/me")
      .then(async (p) => {
        const summary = await api.get("/api/jobs/summary");
        setCompletedCount(summary.finished);
        setProfile(p);
      })
      .catch((err) => {
        if (err.status !== 404) throw err;
        setProfile(null);
      })
      .catch((err) => setError(err.message))
      .finally(() => setProfileLoading(false));
  // pages is a new object on every render; the ref lets the poll below use the latest one
  const pagesRef = useRef(pages);
  pagesRef.current = pages;
  const load = () => Promise.all([loadProfile(), pagesRef.current.reload()]);

  // not in a garage yet: find it by name or place
  useEffect(() => {
    if (profileLoading || profile) return undefined;
    let cancelled = false;
    api
      .getPage(`/api/garages?q=${encodeURIComponent(garageSearch)}`)
      .then((page) => !cancelled && setGarages(page))
      .catch((err) => !cancelled && setError(err.message));
    return () => {
      cancelled = true;
    };
  }, [profileLoading, profile, garageSearch]);

  useEffect(() => {
    load();
    // jobs arrive via the live stream; this slow poll is only a safety net
    return poll(load, 60000);
  }, []);
  useLive(["booking", "notification"], () => load()); // a notification may be the owner's approval

  // share GPS while driving to / working at a customer's location
  const tracking = jobs.some(isTrackable);
  const sharing = useLocationSharing(tracking);

  const joinGarage = async (garageId) => {
    setJoiningId(garageId);
    setError(null);
    try {
      await api.post("/api/garage-members/join", { garageId });
      await load();
    } catch (err) {
      setError(err.message);
    } finally {
      setJoiningId(null);
    }
  };

  const [withdrawing, setWithdrawing] = useState(false);
  const withdraw = async () => {
    setWithdrawing(true);
    setError(null);
    try {
      await api.del("/api/garage-members/me");
    } catch (err) {
      setError(err.message);
    } finally {
      setWithdrawing(false);
    }
    await load();
  };

  const act = async (id, action) => {
    setBusyId(id);
    setError(null);
    try {
      await api.patch(`/api/jobs/${id}/${action}`);
      await load();
    } catch (err) {
      setError(err.message);
    } finally {
      setBusyId(null);
    }
  };

  // completing needs the customer's code; errors are shown inside the job card
  const [completing, setCompleting] = useState(null); // booking id whose code form is open
  const [code, setCode] = useState("");
  const [codeError, setCodeError] = useState(null);
  const submitCode = async (e, id) => {
    e.preventDefault();
    setBusyId(id);
    setCodeError(null);
    try {
      await api.patch(`/api/jobs/${id}/complete`, { code });
      setCompleting(null);
      setCode("");
      await load();
    } catch (err) {
      setCodeError(err.message);
      setCode("");
    } finally {
      setBusyId(null);
    }
  };

  const toggleAvailability = async () => {
    setTogglingAvail(true);
    try {
      await api.patch(`/api/garage-members/me/availability?available=${!profile.available}`);
      await load();
    } catch (err) {
      setError(err.message);
    } finally {
      setTogglingAvail(false);
    }
  };

  if (loading) return html`<${Layout} title="My jobs"><${SkeletonList} count=${3} /><//>`;

  if (!profile) {
    return html`
      <${Layout} title="Join a garage" subtitle="Pick the garage you work at. Its owner approves you before you get jobs.">
        <${Alert} onClose=${() => setError(null)}>${error}<//>
        <div className="field field-icon" style=${{ marginBottom: 12 }}>
          <span className="field-icon-glyph"><${Icon} name="search" size=${17} /></span>
          <input aria-label="Search garages" value=${garageQuery} onInput=${(e) => setGarageQuery(e.target.value)} placeholder="Search your garage by name or place" />
        </div>
        ${!garages && !error && html`<${SkeletonList} count=${3} />`}
        ${garages?.hasMore && html`<p className="hint" style=${{ marginBottom: 10 }}>Showing the first ${garages.items.length}. Type a name or place to find yours.</p>`}
        ${garages?.items.length === 0
          ? html`<div className="card"><${EmptyState} icon="garage" title=${garageSearch ? "No garage found" : "No garages yet"} subtitle=${garageSearch ? "Try part of the name, or the area." : "Once a garage owner registers their garage, it'll show up here."} /></div>`
          : garages?.items.map(
              (g) => html`
                <div key=${g.id} className="card">
                  <div className="person">
                    <div className="page-head-icon" style=${{ width: 44, height: 44 }}><${Icon} name="garage" size=${22} /></div>
                    <div style=${{ minWidth: 0, flex: 1 }}>
                      <p className="card-title">${g.name}</p>
                      <p className="card-sub">${g.address}</p>
                    </div>
                    <${Button} size="sm" loading=${joiningId === g.id} disabled=${joiningId !== null && joiningId !== g.id} onClick=${() => joinGarage(g.id)}>Ask to join<//>
                  </div>
                </div>
              `
            )}
      <//>
    `;
  }

  if (!profile.approved) {
    return html`
      <${Layout} title="Waiting for approval" subtitle=${profile.garage?.name}>
        <${Alert} onClose=${() => setError(null)}>${error}<//>
        <div className="card">
          <${EmptyState} icon="clock" title=${`You asked to join ${profile.garage?.name}`} subtitle="The owner has been told. Once they approve you, jobs show up here by themselves.">
            <${Button} block=${false} variant="outline" loading=${withdrawing} onClick=${withdraw}>Cancel request<//>
          <//>
        </div>
      <//>
    `;
  }

  const active = jobs.filter((j) => ACTIVE_STATUSES.has(j.status));
  const done = jobs.filter((j) => !ACTIVE_STATUSES.has(j.status)); // history: completed, rated and cancelled
  const visible = showDone ? done : active;

  return html`
    <${Layout} title="My jobs" subtitle=${profile.garage?.name}>
      <${Alert} onClose=${() => (setError(null), pages.setError(null))}>${error || pages.error}<//>

      <div className="card">
        <div className="settings-row">
          <div>
            <p className="card-title"><span className=${`online-dot ${profile.available ? "on" : ""}`}></span>${profile.available ? "You're online" : "You're offline"}</p>
            <p className="card-sub">${profile.available ? "New jobs will be assigned to you" : "Go online to receive new jobs"}</p>
          </div>
          <button
            type="button"
            className="switch"
            role="switch"
            aria-checked=${profile.available}
            aria-label="Available for new jobs"
            disabled=${togglingAvail}
            onClick=${toggleAvailability}
          >
            <span className="switch-track"></span><span className="switch-thumb"></span>
          </button>
        </div>
      </div>

      ${tracking && html`<${ShareBanner} state=${sharing.state} />`}

      <div className="stats">
        <div className="stat"><div className="stat-value">${active.length}</div><div className="stat-label">Active</div></div>
        <div className="stat"><div className="stat-value">${completedCount}</div><div className="stat-label">Completed</div></div>
        <div className="stat"><div className="stat-value">${profile.ratingCount ? profile.rating.toFixed(1) : "–"}</div><div className="stat-label">Rating</div></div>
      </div>

      <div className="segmented" role="tablist">
        <button type="button" role="tab" aria-selected=${!showDone} className=${!showDone ? "active" : ""} onClick=${() => setShowDone(false)}>
          To do ${active.length > 0 ? html`<span className="tab-count">${active.length}</span>` : null}
        </button>
        <button type="button" role="tab" aria-selected=${showDone} className=${showDone ? "active" : ""} onClick=${() => setShowDone(true)}>History</button>
      </div>

      ${visible.length === 0 &&
      html`
        <div className="card">
          <${EmptyState}
            icon=${showDone ? "inbox" : "wrench"}
            title=${showDone ? "No finished jobs yet" : "No jobs right now"}
            subtitle=${showDone ? "" : profile.available ? "New assignments show up here automatically." : "You're offline — switch on availability to get jobs."}
          />
        </div>
      `}

      ${visible.map((j) => {
        const directions = mapsLink(j.serviceLatitude, j.serviceLongitude, j.serviceAddress);
        const live = ACTIVE_STATUSES.has(j.status);
        const loaded = Boolean(j.tow?.loadedAt);
        return html`
          <article key=${j.id} className="card fade-in">
            <div className="card-row top">
              <div style=${{ minWidth: 0 }}>
                <p className="card-title">${jobTitle(j)}</p>
                <p className="card-sub">#${j.id} · ${friendlyDate(j.appointmentDate)} · ${humanize(j.vehicle.vehicleType.name)}${j.vehicle.model ? ` ${j.vehicle.model}` : ""}</p>
              </div>
              <${StatusBadge} booking=${j} viewer="technician" />
            </div>
            <div className="meta-list">
              ${j.tow && j.faultType && html`<span className="meta"><${Icon} name="wrench" size=${15} /> ${humanize(j.faultType.name)}</span>`}
              ${j.atGarage && live && html`<span className="meta"><${Icon} name="garage" size=${15} /> The vehicle was towed to your garage</span>`}
              ${j.serviceAddress && !j.atGarage && html`<span className="meta"><${Icon} name="pin" size=${15} /> ${j.serviceAddress}</span>`}
              ${j.tow?.name && !(live && j.status === "IN_PROGRESS") && html`<span className="meta"><${Icon} name="truck" size=${15} /> To ${j.tow.name}</span>`}
              ${live && j.customerName && html`<span className="meta"><${Icon} name="user" size=${15} /> ${j.customerName}${j.vehicle.licensePlate ? ` · ${j.vehicle.licensePlate}` : ""}</span>`}
              ${j.status === "RATED" && html`<span className="meta"><${RatingStars} value=${j.rating} />${j.ratingComment && html`<span className="muted">“${j.ratingComment}”</span>`}</span>`}
            </div>
            ${live &&
            html`
              <div className="btn-row" style=${{ marginTop: 12 }}>
                ${j.customerPhone && html`<a className="btn btn-outline btn-sm" href=${`tel:${j.customerPhone}`}><${Icon} name="phone" size=${15} /><span>Call customer</span></a>`}
                ${directions && !j.atGarage && !loaded && html`<a className="btn btn-outline btn-sm" href=${directions} target="_blank" rel="noopener"><${Icon} name="navigate" size=${15} /><span>Directions</span></a>`}
              </div>
            `}
            ${j.tow && j.status === "IN_PROGRESS" && html`<${DriverTow} booking=${j} onChange=${load} />`}
            ${completing === j.id &&
            html`
              <form className="fade-in" style=${{ marginTop: 14 }} onSubmit=${(e) => submitCode(e, j.id)}>
                <label className="label" htmlFor=${`code-${j.id}`}>Customer's 4-digit completion code</label>
                <input
                  id=${`code-${j.id}`}
                  className="input otp-input"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  maxLength="4"
                  pattern="[0-9]{4}"
                  placeholder="••••"
                  autoFocus
                  value=${code}
                  onChange=${(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 4))}
                />
                ${codeError && html`<p className="hint" style=${{ color: "var(--red)" }}>${codeError}</p>`}
                <p className="hint">The customer sees this code in their app. ${j.tow ? "It confirms the vehicle was dropped off." : "It confirms the job is really done."}</p>
                <div className="btn-row" style=${{ marginTop: 10 }}>
                  <${Button} type="button" variant="outline" size="sm" onClick=${() => { setCompleting(null); setCode(""); setCodeError(null); }}>Cancel<//>
                  <${Button} type="submit" variant="success" size="sm" icon="check" disabled=${code.length !== 4} loading=${busyId === j.id}>Confirm done<//>
                </div>
              </form>
            `}
            <div className="card-footer">
              <span className="price-sm">${priceText(j)}</span>
              <div className="card-actions">
                ${j.status === "ASSIGNED" &&
                j.atGarage &&
                html`<${Button} size="sm" icon="wrench" loading=${busyId === j.id} onClick=${() => act(j.id, "accept")}>Start work<//>`}
                ${j.status === "ASSIGNED" &&
                !j.atGarage &&
                html`
                  <${Button} size="sm" variant="ghost" disabled=${busyId === j.id} onClick=${() => act(j.id, "accept")}>Already here<//>
                  <${Button} size="sm" icon="navigate" loading=${busyId === j.id} onClick=${() => act(j.id, "depart")}>On my way<//>
                `}
                ${j.status === "EN_ROUTE" && html`<${Button} size="sm" icon=${j.tow ? "pin" : "wrench"} loading=${busyId === j.id} onClick=${() => act(j.id, "accept")}>${j.tow ? "I'm here" : "Arrived — start work"}<//>`}
                ${j.status === "IN_PROGRESS" &&
                !j.tow &&
                !j.atGarage &&
                completing !== j.id &&
                html`<${ConfirmButton} size="sm" variant="outline" confirmLabel="Close job, get a tow" disabled=${busyId === j.id} onConfirm=${() => act(j.id, "needs-tow")}>Needs towing<//>`}
                ${j.status === "IN_PROGRESS" &&
                (!j.tow || loaded) &&
                completing !== j.id &&
                html`<${Button} size="sm" variant="success" icon="check" onClick=${() => { setCompleting(j.id); setCode(""); setCodeError(null); }}>${j.tow ? "Dropped off" : "Complete job"}<//>`}
              </div>
            </div>
          </article>
        `;
      })}
      ${showDone && html`<${LoadMore} pages=${pages} />`}
    <//>
  `;
}

/** Tells the technician whether the customer can currently see them on the map. */
function ShareBanner({ state }) {
  if (state === "sharing") {
    return html`<div className="share-banner on" role="status"><span className="online-dot on"></span>Sharing your live location with the customer</div>`;
  }
  if (state === "locating" || state === "idle") {
    return html`<div className="share-banner off" role="status"><${Icon} name="crosshair" size=${16} />Getting your location…</div>`;
  }
  return html`
    <div className="share-banner off" role="alert">
      <${Icon} name="alert" size=${16} />
      ${state === "denied"
        ? "Location access is blocked, so the customer can't see you coming. Allow location for this site in your browser settings."
        : "Your location isn't available right now, so the customer can't track you."}
    </div>
  `;
}
