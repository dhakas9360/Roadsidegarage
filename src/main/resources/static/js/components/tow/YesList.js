import html from "../../lib/html.js";
import Icon from "../Icon.js";

/** Who has said yes already, and who we're waiting for: [{ yes, done, waiting }]. */
export default function YesList({ items }) {
  return html`
    <ul className="tow-yes">
      ${items.map(
        (i, n) => html`<li key=${n} className=${i.yes ? "yes" : ""}><${Icon} name=${i.yes ? "check" : "clock"} size=${16} strokeWidth=${2.6} />${i.yes ? i.done : i.waiting}</li>`
      )}
    </ul>
  `;
}
