import { APP_NAME } from "../../lib/brand.js";
import { useEffect, useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import Icon from "../../components/Icon.js";
import { SkeletonList } from "../../components/Spinner.js";
import { api } from "../../api.js";
import { navigate } from "../../router.js";
import { money } from "../../lib/format.js";
import { useLive } from "../../live.js";

function Stat({ value, label, tone, onClick }) {
  const Tag = onClick ? "button" : "div";
  return html`
    <${Tag} type=${onClick ? "button" : undefined} className=${`stat ${tone || ""} ${onClick ? "stat-link" : ""}`} onClick=${onClick}>
      <div className="stat-value">${value}</div>
      <div className="stat-label">${label}</div>
    <//>
  `;
}

const dayLabel = (iso) => {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(y, m - 1, d).toLocaleDateString(undefined, { weekday: "short" });
};

/** Bookings created per day over the last 7 days: one series, so one hue and no legend. */
function WeekChart({ days }) {
  const max = Math.max(1, ...days.map((d) => d.bookings));
  const total = days.reduce((s, d) => s + d.bookings, 0);
  return html`
    <div className="card">
      <div className="section-head" style=${{ marginBottom: 12 }}>
        <p className="card-title">Bookings, last 7 days</p>
        <span className="muted">${total} total</span>
      </div>
      <div className="week-chart" role="img" aria-label=${days.map((d) => `${dayLabel(d.date)} ${d.bookings}`).join(", ")}>
        ${days.map((d, i) => {
          const isToday = i === days.length - 1;
          return html`
            <div key=${d.date} className="week-col" tabIndex="0" aria-label=${`${dayLabel(d.date)}: ${d.bookings} bookings`}>
              <div className="week-tip">${d.bookings} booking${d.bookings === 1 ? "" : "s"}<br /><span>${d.date}</span></div>
              <div className="week-track">
                <div className=${`week-bar ${d.bookings === 0 ? "zero" : ""}`} style=${{ height: `${(d.bookings / max) * 100}%` }}></div>
              </div>
              <div className=${`week-label ${isToday ? "today" : ""}`}>${isToday ? "Today" : dayLabel(d.date)}</div>
            </div>
          `;
        })}
      </div>
      <table className="sr-only">
        <caption>Bookings per day</caption>
        <tbody>${days.map((d) => html`<tr key=${d.date}><th>${d.date}</th><td>${d.bookings}</td></tr>`)}</tbody>
      </table>
    </div>
  `;
}

export default function AdminDashboard() {
  const [stats, setStats] = useState(null);
  const [error, setError] = useState(null);

  const load = () =>
    api
      .get("/api/admin/stats")
      .then((s) => {
        setStats(s);
        setError(null);
      })
      .catch((err) => setError(err.message));

  useEffect(() => {
    load();
    const t = setInterval(load, 60000);
    return () => clearInterval(t);
  }, []);
  // the admin has no bookings of their own, so this only fires on reconnect; the poll covers the rest
  useLive(["reconnected"], load);

  const u = stats?.users;
  const g = stats?.garages;
  const b = stats?.bookings;
  const attention = stats
    ? [
        b.waitingForTechnician > 0 && {
          text: `${b.waitingForTechnician} booking${b.waitingForTechnician === 1 ? " is" : "s are"} waiting for a technician`,
          to: "/admin/bookings?status=UNASSIGNED",
        },
        g.withoutPrices > 0 && {
          text: `${g.withoutPrices} garage${g.withoutPrices === 1 ? " has" : "s have"} no prices, so customers can't find ${g.withoutPrices === 1 ? "it" : "them"}`,
          to: "/admin/garages?filter=unpriced",
        },
        g.suspended > 0 && { text: `${g.suspended} garage${g.suspended === 1 ? " is" : "s are"} suspended`, to: "/admin/garages?filter=suspended" },
        u.disabled > 0 && { text: `${u.disabled} account${u.disabled === 1 ? " is" : "s are"} disabled`, to: "/admin/users?status=disabled" },
      ].filter(Boolean)
    : [];

  return html`
    <${Layout} title="Admin overview" subtitle=${`The whole ${APP_NAME} platform`}>
      <${Alert} onClose=${() => setError(null)}>${error}<//>
      ${!stats && !error && html`<${SkeletonList} count=${3} />`}
      ${stats &&
      html`
        <div className="fade-in">
          <div className="stats stats-2">
            <${Stat} value=${money(stats.revenue.total)} label="Revenue from finished jobs" />
            <${Stat} value=${money(stats.revenue.last30Days)} label="Last 30 days" />
          </div>

          ${attention.length > 0 &&
          html`
            <div className="card attention">
              <p className="card-title"><${Icon} name="alert" size=${16} className="inline-icon" /> Needs attention</p>
              ${attention.map(
                (a) => html`
                  <button key=${a.to} type="button" className="attention-row" onClick=${() => navigate(a.to)}>
                    <span>${a.text}</span><${Icon} name="chevron" size=${16} />
                  </button>
                `
              )}
            </div>
          `}

          <${WeekChart} days=${stats.last7Days} />

          <h3 className="section-title">Bookings</h3>
          <div className="stats">
            <${Stat} value=${b.total} label="All time" onClick=${() => navigate("/admin/bookings")} />
            <${Stat} value=${b.active} label=${b.waitingForTechnician ? `Active · ${b.waitingForTechnician} waiting` : "Active now"} tone=${b.waitingForTechnician ? "warn" : ""} onClick=${() => navigate("/admin/bookings?status=active")} />
            <${Stat} value=${b.completed} label="Finished" />
            <${Stat} value=${b.cancelled} label="Cancelled" />
            <${Stat} value=${b.averageRating ?? "—"} label="Avg rating" />
            <${Stat} value=${b.total ? `${Math.round((b.completed / b.total) * 100)}%` : "—"} label="Finish rate" />
          </div>

          <h3 className="section-title">People</h3>
          <div className="stats">
            <${Stat} value=${u.total} label="Accounts" onClick=${() => navigate("/admin/users")} />
            <${Stat} value=${u.customers} label="Customers" onClick=${() => navigate("/admin/users?role=ROLE_USER")} />
            <${Stat} value=${u.owners} label="Garage owners" onClick=${() => navigate("/admin/users?role=ROLE_GARAGE_OWNER")} />
            <${Stat} value=${u.technicians} label="Technicians" onClick=${() => navigate("/admin/users?role=ROLE_GARAGE_MEMBER")} />
            <${Stat} value=${u.newLast7Days} label="New this week" />
            <${Stat} value=${u.disabled} label="Disabled" tone=${u.disabled ? "warn" : ""} onClick=${() => navigate("/admin/users?status=disabled")} />
          </div>

          <h3 className="section-title">Garages</h3>
          <div className="stats">
            <${Stat} value=${g.total} label="Garages" onClick=${() => navigate("/admin/garages")} />
            <${Stat} value=${g.technicians} label="Technicians joined" />
            <${Stat} value=${g.suspended} label="Suspended" tone=${g.suspended ? "warn" : ""} onClick=${() => navigate("/admin/garages?filter=suspended")} />
          </div>
        </div>
      `}
    <//>
  `;
}
