import { useEffect, useId, useRef } from 'react';
import { CloseIcon } from './Icons.jsx';

// A pop-up built on the browser's own <dialog>. showModal() gives us, for free: the page behind can't be
// clicked or tabbed to, Esc closes it, and focus goes back to the button that opened it afterwards.
// variant "sheet" slides in from the right (the members panel) instead of sitting in the middle.
export default function Dialog({ open, onClose, title, description, variant = 'modal', children }) {
  const ref = useRef(null);
  // Unique per dialog: a confirmation can open on top of the members panel, and ids must not repeat
  const titleId = useId();
  const descriptionId = useId();

  useEffect(() => {
    const dialog = ref.current;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return (
    <dialog
      ref={ref}
      className={`dialog dialog--${variant}`}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
      // Esc and the close button both end up here, so the parent's "open" state stays in step
      onClose={onClose}
      // A click on the dimmed backdrop lands on the <dialog> itself, not on its contents
      onClick={(event) => event.target === ref.current && onClose()}
    >
      {open && (
        <div className="dialog__body">
          <header className="dialog__header">
            <h2 id={titleId} className="dialog__title">{title}</h2>
            <button type="button" className="icon-button" aria-label="Close" onClick={onClose}>
              <CloseIcon />
            </button>
          </header>
          {description && <p id={descriptionId} className="dialog__description">{description}</p>}
          {children}
        </div>
      )}
    </dialog>
  );
}
