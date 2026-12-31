# Repository conventions

- Document application methods with concise English KDoc (Kotlin's JavaDoc equivalent), including private helpers and lifecycle callbacks. Explain intent, important preconditions, state changes, failure behavior or ownership of resources where relevant. Use parameter/return/throws tags when the contract would otherwise be unclear.
- Give every test a readable, unique name that describes the expected behavior, not an implementation detail or a sequence number. For JVM unit tests use descriptive Kotlin backtick names and KDoc describing the assertion's intent. Keep the tests' behavior unchanged when renaming or documenting.
- Document E2E scenarios and fixture helpers with concise comments/docstrings. Keep model-driven tests opt-in and use disposable emulators with synthetic data.
- Keep the normative behavior and invariant IDs in docs/specification.md in sync with intentional changes. Document resource ownership and persistence contracts in docs/architecture.md. Update the corresponding Lean model and Kotlin tests when a modeled invariant changes; never treat a passing model proof as proof of the Kotlin implementation.
