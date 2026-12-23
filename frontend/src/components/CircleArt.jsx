import photo from '../assets/circle-placeholder.jpg';

// The photo, cropped to a circle and recoloured into the two brand colours (a duotone),
// with a ring of dots around it, one dot per person in the circle.
// Eight places, seven taken. On the register page the empty place fills in: that's you joining.

const CENTER = 200;
const PHOTO_RADIUS = 146;
const RING_RADIUS = 176;
const SLOTS = 8;
const OPEN_SLOT = 3; // lower right

function slotPosition(index) {
  const angle = ((index * 360) / SLOTS + 22.5 - 90) * (Math.PI / 180);
  return {
    x: CENTER + RING_RADIUS * Math.cos(angle),
    y: CENTER + RING_RADIUS * Math.sin(angle),
  };
}

const members = Array.from({ length: SLOTS }, (_, i) => i).filter((i) => i !== OPEN_SLOT);
const newcomer = slotPosition(OPEN_SLOT);

export default function CircleArt({ joining = false }) {
  return (
    <svg className="circle-art" viewBox="0 0 400 400" aria-hidden="true" focusable="false">
      <defs>
        {/* Grey first, then map dark → deep blue, mid → #014BAA, light → #FBF3F0. */}
        <filter id="cu-duotone" colorInterpolationFilters="sRGB">
          <feColorMatrix
            type="matrix"
            values="0.2126 0.7152 0.0722 0 0  0.2126 0.7152 0.0722 0 0  0.2126 0.7152 0.0722 0 0  0 0 0 1 0"
          />
          <feComponentTransfer>
            <feFuncR type="table" tableValues="0.004 0.004 0.984" />
            <feFuncG type="table" tableValues="0.129 0.294 0.953" />
            <feFuncB type="table" tableValues="0.302 0.667 0.941" />
          </feComponentTransfer>
        </filter>
        <clipPath id="cu-photo-clip">
          <circle cx={CENTER} cy={CENTER} r={PHOTO_RADIUS} />
        </clipPath>
      </defs>

      <image
        className="circle-art__photo"
        href={photo}
        x={CENTER - PHOTO_RADIUS}
        y={CENTER - PHOTO_RADIUS}
        width={PHOTO_RADIUS * 2}
        height={PHOTO_RADIUS * 2}
        preserveAspectRatio="xMidYMid slice"
        clipPath="url(#cu-photo-clip)"
        filter="url(#cu-duotone)"
      />

      <circle
        className="circle-art__ring"
        cx={CENTER}
        cy={CENTER}
        r={RING_RADIUS}
        pathLength="1"
        transform={`rotate(-90 ${CENTER} ${CENTER})`}
      />

      {members.map((slot, order) => {
        const { x, y } = slotPosition(slot);
        return (
          <circle
            key={slot}
            className="circle-art__member"
            cx={x}
            cy={y}
            r="7.5"
            style={{ '--order': order }}
          />
        );
      })}

      <circle
        className={`circle-art__newcomer${joining ? ' is-joining' : ''}`}
        cx={newcomer.x}
        cy={newcomer.y}
        r="9"
      />
    </svg>
  );
}
