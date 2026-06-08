# Repository Guidelines

## Project Structure & Module Organization

This repository is split into two primary modules. `vue-frontend/` contains the Vue 3 + Vite + TypeScript client; source lives in `src/`, static assets in `public/static/`, design notes in `docs/`, and build output in `dist/`. `java-backend/` contains the Spring Boot backend; Java code lives in `src/main/java/com/mygpt/javabackend`, configuration in `src/main/resources/application.yml`, tests in `src/test/java`, API/database docs in `docs/`, and uploaded runtime files in `storage/`. Read the module-level `AGENTS.md` before making changes inside either module.

## Build, Test, and Development Commands

Run commands from the module directory.

- `cd vue-frontend && npm run dev`: start the Vite dev server.
- `cd vue-frontend && npm run build`: run `vue-tsc --noEmit` and build production assets.
- `cd vue-frontend && npm run type-check`: run TypeScript/Vue type checking only.
- `cd vue-frontend && npm run lint`: run ESLint with automatic fixes.
- `cd java-backend && mvn spring-boot:run`: start the backend service, normally on port `8080`.
- `cd java-backend && mvn -q -DskipTests compile`: quick backend compile check.
- `cd java-backend && mvn test`: run backend JUnit tests.

## Coding Style & Naming Conventions

Frontend code uses 2-space indentation, single quotes, no semicolons, PascalCase Vue components, `*View.vue` page files, domain-based Pinia stores in `src/stores/`, and API clients in `src/api/`. Backend code uses Java 17, 4-space indentation, lowercase packages, PascalCase classes, and clear Spring suffixes such as `*Controller`, `*Service`, `*Repository`, and `*Config`.

## Testing Guidelines

Backend tests use JUnit 5 and Spring test support. Name test classes `*Test.java` or `*Tests.java` and mirror the production package path under `java-backend/src/test/java`. The frontend currently has type-check/build validation but no dedicated test script; for UI changes, at minimum run `npm run type-check` and `npm run build`.

## Commit & Pull Request Guidelines

This checkout does not include Git history, so no existing commit pattern can be inferred. Use short, scoped conventional-style messages, for example `feat(frontend): add model selector state` or `fix(backend): validate prompt payload`. PRs should describe the change, list validation commands run, link related issues, and include screenshots or request/response examples for UI and API behavior changes.

## Security & Configuration Tips

Do not commit secrets, local credentials, generated `node_modules/`, `dist/`, `target/`, or transient uploads/logs. Keep API contracts aligned with `java-backend/docs/API设计文档.md` and frontend behavior aligned with `vue-frontend/docs/`.
