import { initials } from '../format.js';

// Initials in a circle. Decorative: the person's name is always written next to it.
export default function Avatar({ name, size = 'normal' }) {
  return (
    <span className={`exp-avatar${size === 'small' ? ' exp-avatar--small' : ''}`} aria-hidden="true">
      {initials(name)}
    </span>
  );
}
