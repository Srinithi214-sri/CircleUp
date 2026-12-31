export default function Wordmark({ className = '' }) {
  return (
    <span className={`wordmark ${className}`.trim()}>
      <svg className="wordmark__mark" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
        <circle cx="12" cy="12" r="8" fill="none" stroke="currentColor" strokeWidth="3.2" />
        <circle className="wordmark__dot" cx="17.66" cy="6.34" r="3" fill="currentColor" />
      </svg>
      CircleUp
    </span>
  );
}
