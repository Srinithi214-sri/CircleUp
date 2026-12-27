export function Loading({ children }) {
  return (
    <p className="media-state" role="status">
      {children}
    </p>
  );
}

export function LoadError({ message, onRetry }) {
  return (
    <div className="media-state" role="alert">
      <p>{message}</p>
      <button type="button" className="button button--small" onClick={onRetry}>
        Try again
      </button>
    </div>
  );
}

export function Empty({ children, action }) {
  return (
    <div className="media-state">
      <p>{children}</p>
      {action}
    </div>
  );
}
