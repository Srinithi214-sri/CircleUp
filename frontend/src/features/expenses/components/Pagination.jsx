import { ChevronLeftIcon, ChevronRightIcon } from './Icons.jsx';

// Previous / next for a Spring Data page ({ number, totalPages, first, last }). Pages are counted
// from 1 on screen and from 0 by the API.
export default function Pagination({ page, onChange, label }) {
  if (!page || page.totalPages <= 1) return null;
  return (
    <nav className="exp-pager" aria-label={label}>
      <button
        type="button"
        className="button button--small exp-button-outline"
        onClick={() => onChange(page.number - 1)}
        disabled={page.first}
      >
        <ChevronLeftIcon />
        Previous
      </button>
      <p className="exp-pager__where" aria-live="polite">
        Page {page.number + 1} of {page.totalPages}
      </p>
      <button
        type="button"
        className="button button--small exp-button-outline"
        onClick={() => onChange(page.number + 1)}
        disabled={page.last}
      >
        Next
        <ChevronRightIcon />
      </button>
    </nav>
  );
}
