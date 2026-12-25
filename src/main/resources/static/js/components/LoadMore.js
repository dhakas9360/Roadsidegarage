import html from "../lib/html.js";
import Button from "./Button.js";

/** The button under a list from usePages; nothing when everything is shown. */
export default function LoadMore({ pages, label = "Show older" }) {
  if (!pages.hasMore) return null;
  return html`
    <div className="load-more">
      <${Button} variant="outline" size="sm" loading=${pages.loadingMore} onClick=${pages.loadMore}>${label}<//>
    </div>
  `;
}
