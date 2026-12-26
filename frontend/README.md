# CircleUp frontend

Login, register and a first dashboard for CircleUp, built with React and Vite.

## Run it

Start the backend first (`docker compose up --build -d` in the repository root), then:

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173.

The app calls the API gateway at `http://localhost:9080`. To use another address, copy `.env.example` to `.env.local` and change `VITE_API_URL`.
The dev server must run on port 5173 (or 3000): those are the only origins the gateway allows (CORS, in `api-gateway/apisix.yaml`).

## How sign-in works

| Screen | Calls | Then |
| --- | --- | --- |
| Register | `POST /users/register`, then `POST /users/login` with the same details. The phone number is optional and sent as `+919876543210` (no spaces), so one number can't be registered twice in different formats | saves the token, opens the dashboard |
| Log in | `POST /users/login` (returns an access token and a refresh token) | saves both tokens, opens the dashboard (or the invite link you opened before logging in) |

The access token is kept in `localStorage` under `circleup.token`, and the refresh token under `circleup.refreshToken`. The app reads your name and id from the access token. It lasts 15 minutes; `request()` in `src/api.js` gets a new pair from `POST /users/refresh` when it runs out, or when the gateway answers 401. If that is refused too, you're sent to log in. Logging out also calls `POST /users/logout`, which cancels the refresh token.

## Circles (group-service)

The dashboard is concept A, "Card thread", from the design canvas. The app says "circle" where group-service says "group".

| Address | What you see | Calls |
| --- | --- | --- |
| `/dashboard` | Your circles in the blue sidebar; on a wide screen the first one opens | `GET /groups` |
| `/groups/:groupId` | The circle: header with the invite code, your balance, a thread of what happened, and "Add to this circle" | `GET /groups/{id}`, `GET /groups/{id}/invite` (owner and admins), `GET /api/expenses/group/{id}`, `GET /api/expenses/group/{id}/debts` |
| `/join/:code` | Joins straight away, then opens the circle. Logged out? Log in first, then it carries on | `POST /groups/join` |
| `/invite/:token` | A personal invite link (from an email or a phone message). Same as above; if the email invite was for another address, it offers to log in with another account | `POST /groups/invites/{token}/accept` |

What works, and who can do it (group-service enforces the same rules):

| Action | Where | Who |
| --- | --- | --- |
| Create a circle | `+` in the sidebar | anyone |
| Join with a code | link icon in the sidebar, or an invite link | anyone |
| Invite someone by email or phone, see and cancel open invites | "Invite" in the sidebar | owner, admins |
| See and copy the invite code or link | header pill, or "Invite" in the sidebar ("Or share the circle's code") | owner, admins |
| Make a new code (the old one stops working) | "Invite" in the sidebar | owner, admins |
| Edit name and description | Members, then Circle settings | owner, admins |
| Make admin / make member, make owner | Members, then `…` next to a person | owner |
| Remove someone | Members, then `…` | owner (anyone), admins (members only) |
| Leave | Members, then `…` next to you | everyone but the owner |
| Delete the circle | Members, then Circle settings | owner |

Above the thread, a blue card sums up where you stand: "In this circle you get back ₹1,500" or "you owe ₹1,200", and who it's with (up to three people). It adds up the simplified debts, so the total matches the Balances tab; only payments marked as paid count. Its button opens Balances, or Settle up when you owe. Once you're settled it becomes a one-line note, and it's hidden until the circle has an expense (`components/BalanceCard.jsx`).

The thread shows who started the circle, who joined, and the 30 latest expenses (from expense-service). "Add an expense" and "Settle up" open the expense screens; their "Back to circle" link returns here.

**Placeholders:** events. "Plan event" and "Plan an event" are disabled with a "Soon" tag, and the thread ends with a "Coming soon" card. When event-service has a screen, put its cards into `features/groups/components/Thread.jsx` (`buildThread` already sorts everything by day) and turn the buttons into links. Chat and calls are separate screens.

On a phone the sidebar and the circle take turns: the list first, then the circle with a "Your circles" back link.

## Files

```
src/
  api.js                 calls to the gateway and error handling
  auth.js                saving and reading the token; where to go after logging in
  App.jsx                routes
  components/            shared: AuthLayout, CircleArt, Field, PasswordField, Wordmark
  pages/                 LoginPage, RegisterPage
  features/
    groups/              circles (group-service)
      api.js             every group-service call the screens use
      GroupsLayout.jsx   sidebar + the open circle
      pages/             NoCirclePage (/dashboard), CirclePage (/groups/:id), JoinPage (/join/:code)
      components/        Sidebar, Thread, MembersPanel, InviteCode, CircleDialogs, Dialog, ...
      groups.css         the circle screens' styles
    expenses/            expenses, balances, settling up (expense-service)
  styles.css             shared styles; colours are at the top
```

## Placeholder photo

`src/assets/circle-placeholder.jpg` is by [Jonathan Castañeda](https://unsplash.com/@jonathecreator) on Unsplash (Unsplash License: free to use, credit appreciated but not required).
The page recolours it in the two brand colours with an SVG filter, so any replacement photo will match the theme automatically.
