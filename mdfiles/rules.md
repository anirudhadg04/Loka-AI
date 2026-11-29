
# GitHub Repository & Deployment Requirements

## 1. Public GitHub Repository
- Keep your GitHub repository **public** so the evaluation team can access the source code.
- Ensure all required application files are committed and pushed.

## 2. Docker Configuration
- Add a `docker-compose.yml` file to the root directory.
- The application must be startable using a single command:

  ```bash
  docker compose up --build
  ```

## 3. Application Port
- Expose the application through a port configured in `docker-compose.yml`.
- Example:

  ```yaml
  ports:
    - "3000:3000"
  ```

- The exposed port must display the actual application interface, not a default server page.
- Ensure the application listens on `0.0.0.0`, not just `localhost`.

## 4. No Mandatory API Keys
- The application must start and display its main screen without requiring secret API keys.
- Do not make OpenAI, Google, or other third-party API keys mandatory for startup.
- If a feature requires an API key, display a clear message such as:

  `API key not configured. Please add your key to enable this feature.`

- Core application functionality and the main interface must remain accessible.

## 5. Environment Variables
- If the application uses environment variables, include a `.env.example` file in the repository.
- Provide placeholder values rather than actual secrets.
- The application must start successfully even when no `.env` file exists.
- Never commit real API keys, tokens, passwords, or credentials.

## 6. Original Code Requirement
- Write approximately **300 lines or more of original code** during the hackathon.
- The implementation must demonstrate meaningful development effort.
- Do not rely on a starter template with only minor modifications.
- Ensure the repository reflects substantial original functionality and implementation.

## 7. Final Verification Checklist

Before submitting, verify:

- [ ] GitHub repository is public.
- [ ] `docker-compose.yml` exists in the root directory.
- [ ] `docker compose up --build` starts the application successfully.
- [ ] The configured port opens the actual application.
- [ ] The application listens on `0.0.0.0`.
- [ ] Main screen loads without API keys.
- [ ] Optional API-dependent features handle missing keys gracefully.
- [ ] `.env.example` exists if environment variables are used.
- [ ] No real secrets or credentials are committed.
- [ ] Approximately 300+ lines of meaningful original code are implemented.
- [ ] Changes are committed and pushed to GitHub.
