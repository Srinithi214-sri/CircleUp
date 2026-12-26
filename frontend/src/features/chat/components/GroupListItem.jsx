import CircleRing from '../../groups/components/CircleRing.jsx';
import { memberCount } from '../../groups/format.js';
import { formatMessageTime, latestPreviewText } from '../chatUtils.js';

export default function GroupListItem({ group, active, summary, unreadCount = 0, myId, onSelect }) {
  const preview = latestPreviewText(summary?.lastMessage, myId) || memberCount(group.memberCount);
  const time = summary?.lastMessage?.createdAt ? formatMessageTime(summary.lastMessage.createdAt) : '';

  return (
    <button
      type="button"
      className={`chat-group-item${active ? ' is-active' : ''}`}
      aria-current={active ? 'true' : undefined}
      onClick={() => onSelect(group.groupId)}
    >
      <CircleRing count={group.memberCount} />
      <span className="chat-group-item__text">
        <span className="chat-group-item__name">{group.groupName}</span>
        <span className="chat-group-item__preview">{preview}</span>
      </span>
      <span className="chat-group-item__right">
        {time && <span className="chat-group-item__time">{time}</span>}
        {unreadCount > 0 && (
          <span className="chat-unread-badge" aria-label={`${unreadCount} unread messages`}>
            {unreadCount > 99 ? '99+' : unreadCount}
          </span>
        )}
      </span>
    </button>
  );
}
