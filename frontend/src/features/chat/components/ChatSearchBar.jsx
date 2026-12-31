import { useState } from 'react';
import { describeError } from '../../groups/errors.js';
import { searchChatMessages } from '../api.js';
import { formatMessageTime } from '../chatUtils.js';

export default function ChatSearchBar({ groupId, onClose }) {
  const [query, setQuery] = useState('');
  const [results, setResults] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const runSearch = async (e) => {
    e.preventDefault();
    const trimmed = query.trim();
    if (!trimmed || busy) return;
    setBusy(true);
    setError('');
    try {
      const hits = await searchChatMessages(trimmed, [groupId], { limit: 20 });
      setResults(Array.isArray(hits) ? hits : []);
    } catch (err) {
      setError(describeError(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="chat-search">
      <form className="chat-search__form" onSubmit={runSearch}>
        <label className="sr-only" htmlFor="chat-search-input">Search messages</label>
        <input
          id="chat-search-input"
          className="chat-search__input"
          type="search"
          placeholder="Search messages in this circle…"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
        <button type="submit" className="chat-search__btn" disabled={busy || !query.trim()}>
          {busy ? 'Searching…' : 'Search'}
        </button>
        <button type="button" className="chat-search__close" aria-label="Close search" onClick={onClose}>
          ×
        </button>
      </form>
      {error && <p className="chat-search__error" role="alert">{error}</p>}
      {results && (
        <div className="chat-search__results" role="region" aria-label="Search results">
          {results.length === 0 ? (
            <p className="chat-search__empty">No matching messages found.</p>
          ) : (
            <ul className="chat-search__list">
              {results.map((hit) => (
                <li key={hit.id} className="chat-search__item">
                  <div className="chat-search__meta">
                    <strong>{hit.senderUsername || 'Member'}</strong>
                    <time dateTime={hit.createdAt}>{formatMessageTime(hit.createdAt)}</time>
                  </div>
                  <p className="chat-search__text">{hit.content}</p>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}
