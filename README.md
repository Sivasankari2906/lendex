# Lendex

Loan and EMI tracker: borrowers, loans, interest payments, EMIs, reminders and email OTP sign-up.

- **Backend:** Spring Boot 3, Spring Security, JWT, PostgreSQL (`backend`)
- **Frontend:** React (`frontend`)

## Configuration

No secrets are stored in the repo. The backend reads them from environment variables:

| Variable | Required | Description |
|---|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | yes | PostgreSQL connection |
| `LENDEX_JWT_SECRET` | yes | JWT signing secret, at least 32 characters. The backend will not start without it. |
| `MAIL_PROVIDER` | no | `smtp` (default, Gmail), `gmail` (Gmail API over HTTPS, for hosts that block SMTP) or `brevo` (HTTPS API) |
| `GMAIL_CLIENT_ID`, `GMAIL_CLIENT_SECRET`, `GMAIL_REFRESH_TOKEN` | with `gmail` | OAuth client and refresh token for your own Gmail. The backend will not start with `MAIL_PROVIDER=gmail` and any of them (or `MAIL_FROM`) empty. |
| `GMAIL_TOKEN_URL`, `GMAIL_API_BASE` | no | Default to `https://oauth2.googleapis.com/token` and `https://gmail.googleapis.com` (only change them for tests) |
| `BREVO_API_KEY` | with `brevo` | Brevo API key. The backend will not start with `MAIL_PROVIDER=brevo` and no key. |
| `BREVO_BASE_URL` | no | Defaults to `https://api.brevo.com` |
| `MAIL_FROM` | no | Sender address (with `gmail`: the Gmail account you authorised), defaults to `MAIL_USERNAME`, then `lendex.team@gmail.com`. With `brevo` it must be a verified sender. |
| `MAIL_USERNAME` | no | Sender address, defaults to `lendex.team@gmail.com` |
| `MAIL_PASSWORD` | for email | Gmail app password for that address (OTP and reset emails) |
| `TEXTBEE_API_KEY`, `TEXTBEE_DEVICE_ID`, `TEXTBEE_BASE_URL` | for SMS | [textbee](https://github.com/textbee/textbee) gateway settings. Without a key, OTPs go by email. |
| `FRONTEND_URL` | no | Base URL for reset links, defaults to `http://localhost:3000` |
| `CORS_ALLOWED_ORIGINS` | in production | Comma separated browser origins allowed to call the API, defaults to `http://localhost:3000` |
| `PORT` | no | Port the backend listens on, defaults to `8080` (hosting platforms set it) |
| `REACT_APP_API_URL` | frontend build | Backend API URL baked into the React build, for example `https://your-backend.example.com/api`. Set it before `npm run build` (or as a Docker build arg). |

Copy `.env.example` to `.env` and fill it in. On a hosting platform (Render, Railway), set the same variables in its settings.

## Deploy on Railway / Render

The backend is one Docker image built from `backend/Dockerfile` (Java 17, builds the jar itself). The Dockerfile works with the repo root or `backend/` as the build context.

1. Create a PostgreSQL database on the platform and copy its JDBC URL, user and password.
2. Create a web service from this repo using the Dockerfile `backend/Dockerfile` (Render: `render.yaml` Blueprint; Railway: `railway.json`, or set Root Directory to `backend`).
3. Set these variables on the backend service: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `LENDEX_JWT_SECRET`, `MAIL_PASSWORD` (and `MAIL_USERNAME` if you do not use `lendex.team@gmail.com`), `TEXTBEE_API_KEY` and `TEXTBEE_DEVICE_ID` for SMS, `FRONTEND_URL` and `CORS_ALLOWED_ORIGINS` (both the public URL of the frontend, for example `https://lendex-frontend.onrender.com`). Do not set `PORT`; the platform provides it.
4. Health check path: `/actuator/health` (public, returns `{"status":"UP"}`; no other actuator endpoint is exposed).
5. Deploy the frontend as a second service from `frontend/Dockerfile` (or a static site) with `REACT_APP_API_URL=https://<backend-host>/api` set at build time.

The backend starts only when `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` and `LENDEX_JWT_SECRET` are set.

## SMS setup (textbee, open source)

1. Install the textbee Android app on a phone with a SIM (from textbee.dev/download), or self-host the server from the textbee repo.
2. Create an account, add the phone as a device and copy the API key.
3. Set `TEXTBEE_API_KEY` (and `TEXTBEE_DEVICE_ID` to choose a phone). Verification codes then go out by SMS from that phone (reminders still use email).

## Send email with your own Gmail (works on free hosts)

Render's and Railway's free plans block outbound SMTP (ports 25, 465, 587), so Gmail over SMTP fails there. HTTPS (port 443) is open, so Lendex can send through Google's Gmail API with an OAuth refresh token from your own Gmail account. No email vendor is involved.

One-time Google setup:

1. Create a project at [console.cloud.google.com](https://console.cloud.google.com/projectcreate).
2. Enable the Gmail API for it (APIs & Services, Library, Gmail API, Enable).
3. Configure the OAuth consent screen: user type External, add your Gmail address as a test user, and add the scope `https://www.googleapis.com/auth/gmail.send`. Then click **Publish app** so it is in production. In "Testing" status Google expires refresh tokens after 7 days. If Google shows an "unverified app" warning when you sign in, choose Advanced and continue (it is your own app).
4. Create an OAuth client (Credentials, Create credentials, OAuth client ID) of type **Desktop app**. Note the client ID and client secret.
5. Run the helper on your computer (Node 18+, no install needed) and sign in with the Gmail account that should send the mail:

   ```bash
   GMAIL_CLIENT_ID=<client id> GMAIL_CLIENT_SECRET=<client secret> node tools/gmail-refresh-token.mjs
   ```

   It opens your browser, waits on `127.0.0.1` for Google's answer, and writes only the refresh token to `gmail-refresh-token.txt` (mode 600; the terminal shows just its first 4 characters). Do not commit that file.
6. Set the three values on the backend (Render dashboard, or `.env` locally): `MAIL_PROVIDER=gmail`, `GMAIL_CLIENT_ID`, `GMAIL_CLIENT_SECRET`, `GMAIL_REFRESH_TOKEN` (the file's content) and `MAIL_FROM` (that Gmail address).

Variables: `MAIL_PROVIDER=gmail`, `GMAIL_CLIENT_ID`, `GMAIL_CLIENT_SECRET`, `GMAIL_REFRESH_TOKEN`, `MAIL_FROM`. The backend refuses to start if any of the last four is empty. Gmail limits a personal account to about 500 messages a day. If the token is revoked (you remove the app in your Google account) the backend logs `Gmail email failed` and OTP requests answer 503 until you run the helper again.

Helper tests: `node --test tools/*.test.mjs`.

## Email on free hosts (Brevo)

Render's free web services cannot send outbound traffic on ports 25, 465 or 587 ([Render docs](https://render.com/docs/free.md)), so Gmail SMTP does not work there and OTP and password-reset emails fail. HTTPS (port 443) is allowed, so Lendex can send through Brevo's email API instead:

1. Create a free account at brevo.com (300 emails a day).
2. In Brevo, add and verify your sender address (Senders, Domains & Dedicated IPs, Senders). Brevo rejects mail from unverified senders.
3. Create an API key (SMTP & API, API Keys).
4. Set `MAIL_PROVIDER=brevo`, `BREVO_API_KEY=<key>` and `MAIL_FROM=<the verified sender>` on the backend service. `render.yaml` already sets `MAIL_PROVIDER=brevo` and `MAIL_FROM`; you add the key in the Render dashboard.

Without `MAIL_PROVIDER` the backend keeps using SMTP (`MAIL_USERNAME`, `MAIL_PASSWORD`).

## Run locally

```bash
docker compose up --build        # uses .env
```

Or run the backend with `cd backend && ./mvnw spring-boot:run` after exporting the variables, and the frontend with `cd frontend && npm install && npm start`.

## Tests

```bash
cd backend && ./mvnw test        # uses in-memory H2 and an embedded PostgreSQL (no Docker), no external services needed
```

## Keeping secrets out of the repo

Passwords and keys live only in environment variables (see `.env.example`), never in files. To stop one being committed by accident:

```bash
brew install gitleaks              # open-source secret scanner
git config core.hooksPath .githooks   # run once per clone
```

Every commit is then scanned (`.gitleaks.toml` also catches literal passwords in config files). On GitHub, also turn on **Settings, Code security, Secret scanning and Push protection**, which are free for public repos.
