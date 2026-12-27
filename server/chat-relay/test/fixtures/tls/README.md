Test-only TLS files for `test/tls.test.ts`: a throwaway CA (its key was deleted after signing) and a certificate for
127.0.0.1 / localhost with its key. Nothing outside these tests trusts this CA. Never use them for anything else; for
local TLS against the app, run `npm run tls:dev`.
