import { ringDots } from '../format.js';

// The little picture next to each circle: a ring with one dot per member (up to 8), as in the design.
export default function CircleRing({ count, size = 40 }) {
  const radius = size * 0.35;
  return (
    <svg className="ring" width={size} height={size} viewBox={`0 0 ${size} ${size}`} aria-hidden="true" focusable="false">
      <circle cx={size / 2} cy={size / 2} r={radius} fill="none" stroke="currentColor" strokeOpacity="0.4" strokeWidth="1.5" />
      {ringDots(count, { size, radius }).map((dot, i) => (
        <circle key={i} cx={dot.x} cy={dot.y} r={size * 0.075} fill="currentColor" />
      ))}
    </svg>
  );
}
