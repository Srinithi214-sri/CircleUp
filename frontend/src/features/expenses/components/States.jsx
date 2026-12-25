// The three states every screen that loads data can be in, besides showing it.

export function Loading({ children }) {
  return (
    <p className="exp-state" role="status">
      {children}
    </p>
  );
}

export function LoadError({ message, onRetry }) {
  return (
    <div className="exp-state" role="alert">
      <p>{message}</p>
      <button type="button" className="button button--small" onClick={onRetry}>
        Try again
      </button>
    </div>
  );
}

export function Empty({ children, action }) {
  return (
    <div className="exp-state exp-state--empty">
      <p>{children}</p>
      {action}
    </div>
  );
}
