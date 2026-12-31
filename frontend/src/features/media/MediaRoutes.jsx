import { Link, Route, Routes, useOutletContext, useParams } from 'react-router';
import MediaLayout from './components/MediaLayout.jsx';
import { Empty } from './components/States.jsx';
import AlbumPage from './pages/AlbumPage.jsx';
import FavoritesPage from './pages/FavoritesPage.jsx';
import GroupMediaPage from './pages/GroupMediaPage.jsx';
import './media.css';

function NotFound() {
  const { base } = useOutletContext();
  return (
    <Empty action={<Link className="button button--small" to={base}>Go to photos</Link>}>
      There’s nothing at this address.
    </Empty>
  );
}

// Everything under /groups/:groupId/media. Keyed by circle, so nothing carries over when switching.
export default function MediaRoutes() {
  const { groupId } = useParams();
  return (
    <Routes key={groupId}>
      <Route element={<MediaLayout />}>
        <Route index element={<GroupMediaPage />} />
        <Route path="albums/:albumId" element={<AlbumPage />} />
        <Route path="favorites" element={<FavoritesPage />} />
        <Route path="*" element={<NotFound />} />
      </Route>
    </Routes>
  );
}
