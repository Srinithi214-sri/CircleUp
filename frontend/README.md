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
| Register | `POST /users/register`, then `POST /users/login` with the same details | saves the token, opens the dashboard |
| Log in | `POST /users/login` (the response body is the JWT) | saves the token, opens the dashboard |
| Dashboard | `GET /groups` with `Authorization: Bearer <token>` | lists your groups; a 401 logs you out |

The token is kept in `localStorage` under `circleup.token`. The app reads your name and id from it, and treats it as gone once its `exp` time has passed.

## Files

```
src/
  api.js                 calls to the gateway and error handling
  auth.js                saving and reading the token
  App.jsx                routes: /login, /register, /dashboard
  components/
    AuthLayout.jsx       form on the left, photo panel on the right
    CircleArt.jsx        the circular photo and its ring of dots
    Field.jsx            labelled input with hint and error
    PasswordField.jsx    password input with Show/Hide
    Wordmark.jsx         the CircleUp logo
  pages/                 LoginPage, RegisterPage, DashboardPage
  styles.css             all styles; colours are at the top
```

## Placeholder photo

`src/assets/circle-placeholder.jpg` is by [Jonathan Castañeda](https://unsplash.com/@jonathecreator) on Unsplash (Unsplash License: free to use, credit appreciated but not required).
The page recolours it in the two brand colours with an SVG filter, so any replacement photo will match the theme automatically.
