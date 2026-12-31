import { useEffect, useState } from 'react';
import { downloadPhoto, getThumbnail } from '../../media/api.js';

export default function AttachmentThumb({ attachment }) {
  const [src, setSrc] = useState(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let active = true;
    let objectUrl = null;
    if (!attachment?.mediaId) return undefined;

    const loader = attachment.hasThumbnail ? getThumbnail : downloadPhoto;
    loader(attachment.mediaId)
      .then((blob) => {
        if (!active) return;
        objectUrl = URL.createObjectURL(blob);
        setSrc(objectUrl);
      })
      .catch(() => {
        if (active) setFailed(true);
      });

    return () => {
      active = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [attachment?.mediaId, attachment?.hasThumbnail]);

  const handleOpenOriginal = async () => {
    try {
      const blob = await downloadPhoto(attachment.mediaId);
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = attachment.originalFilename || 'attachment';
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 5000);
    } catch {
      // Ignore transient download failure
    }
  };

  if (failed) {
    return (
      <button type="button" className="chat-attachment chat-attachment--fallback" onClick={handleOpenOriginal}>
        {attachment.originalFilename || 'Image'}
      </button>
    );
  }

  if (!src) {
    return <div className="chat-attachment chat-attachment--loading">Loading image…</div>;
  }

  return (
    <button
      type="button"
      className="chat-attachment"
      title={`Download ${attachment.originalFilename || 'image'}`}
      onClick={handleOpenOriginal}
    >
      <img src={src} alt={attachment.originalFilename || 'Chat attachment'} />
    </button>
  );
}
