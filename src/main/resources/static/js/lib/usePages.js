import { useEffect, useRef, useState } from "react";
import { api } from "../api.js";

const MAX_SIZE = 200; // the server's limit per request

/**
 * A long list that loads a page at a time, newest first.
 *
 * path: the list's address (null = nothing to load yet). When it changes, the list starts over.
 * isPaged: which items the pages run through. Booking lists always contain every active booking, and only
 *          the finished ones come in pages, so "older" continues from the oldest finished one.
 *
 * reload() refreshes everything already on screen in one request, so live updates never shorten the list
 * or leave old copies behind (up to MAX_SIZE items).
 */
export default function usePages(path, { size = 20, isPaged = () => true } = {}) {
  const [state, setState] = useState({ items: [], hasMore: false, loading: Boolean(path), path });
  const [error, setError] = useState(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const request = useRef(0); // only the latest request may change the list
  const current = useRef(state);
  current.current = state;

  const url = (params) => `${path}${path.includes("?") ? "&" : "?"}${new URLSearchParams(params)}`;
  const pagedItems = () => current.current.items.filter(isPaged);

  const loadFirst = async (count) => {
    const mine = ++request.current;
    setLoadingMore(false);
    try {
      const page = await api.getPage(url({ size: count }));
      if (mine !== request.current) return;
      setState({ ...page, loading: false, path });
      setError(null);
    } catch (err) {
      if (mine !== request.current) return;
      setState((s) => ({ ...s, loading: false }));
      setError(err.message);
    }
  };

  const reload = async () => {
    if (path) await loadFirst(Math.min(MAX_SIZE, Math.max(size, pagedItems().length)));
  };

  const loadMore = async () => {
    const shown = pagedItems();
    if (!path || !shown.length) return;
    const mine = ++request.current;
    setLoadingMore(true);
    try {
      const page = await api.getPage(url({ size, before: Math.min(...shown.map((x) => x.id)) }));
      if (mine !== request.current) return;
      setState((s) => ({ ...s, items: [...s.items, ...page.items], hasMore: page.hasMore }));
      setError(null);
    } catch (err) {
      if (mine === request.current) setError(err.message);
    }
    if (mine === request.current) setLoadingMore(false);
  };

  useEffect(() => {
    setError(null);
    setState({ items: [], hasMore: false, loading: Boolean(path), path });
    if (path) loadFirst(size);
    return () => {
      request.current += 1; // ignore answers that arrive after leaving
    };
  }, [path]);

  /** change items already on screen, e.g. after an action returned the updated one */
  const update = (fn) => setState((s) => ({ ...s, items: fn(s.items) }));

  // the address just changed and its first page isn't here yet: don't show the previous list or "nothing here"
  const shown = state.path === path ? state : { items: [], hasMore: false, loading: Boolean(path) };
  return { items: shown.items, hasMore: shown.hasMore, loading: shown.loading, error, setError, loadingMore, reload, loadMore, update };
}
