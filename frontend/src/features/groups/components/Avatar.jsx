import { initials } from '../format.js';

// Initials in a round badge. "you" gets the outlined style the design uses for the current user.
export default function Avatar({ name, you = false, size }) {
  return (
    <span className={`avatar${you ? ' avatar--you' : ''}${size ? ` avatar--${size}` : ''}`} aria-hidden="true">
      {initials(name)}
    </span>
  );
}
