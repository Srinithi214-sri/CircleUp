import { Outlet, useLocation } from 'react-router';
import CircleArt from './CircleArt.jsx';
import Wordmark from './Wordmark.jsx';

const CAPTIONS = {
  login: 'Plans, costs and people, all in one circle.',
  register: 'Every circle has room for one more.',
};

// Form on the left, photo panel on the right. Both /login and /register render inside it,
// so the panel stays on screen while the form changes.
export default function AuthLayout() {
  const { pathname } = useLocation();
  const variant = pathname === '/register' ? 'register' : 'login';

  return (
    <div className="auth">
      <main className="auth__form-side">
        <Wordmark />
        {/* key: replay the short entrance animation when switching between the two forms */}
        <div className="auth__form" key={variant}>
          <Outlet />
        </div>
      </main>

      <aside className="auth__art-side">
        <div className="auth__art">
          <CircleArt joining={variant === 'register'} />
          <p className="auth__caption">{CAPTIONS[variant]}</p>
        </div>
        <p className="auth__credit">
          Photo:{' '}
          <a href="https://unsplash.com/@jonathecreator" target="_blank" rel="noreferrer">
            Jonathan Castañeda
          </a>{' '}
          / Unsplash
        </p>
      </aside>
    </div>
  );
}
