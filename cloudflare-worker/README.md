# LiveSub Cloudflare Worker (translation baseline)

This Worker adapts LiveSub's existing HTTPS API to Cloudflare Workers AI.
It uses Meta's hosted `@cf/meta/m2m100-1.2b` multilingual text-translation model.

## Important limitations

- This translates recognized text only. It does not capture or recognize audio.
- It is not film-grade/context-aware translation. `recent_context` and `glossary`
  are accepted for API compatibility but are not used by this model adapter.
- Cloudflare Workers Free currently includes 100,000 Worker requests/day.
  Workers AI currently includes 10,000 Neurons/day on the Free plan. After the
  daily AI allowance is exhausted, inference can stop until the reset. Limits and
  pricing can change; check the linked official docs before use.
- This is not unlimited lifetime hosting. It may be unsuitable for long films or
  many users. Do not promise a public multi-user service from this prototype.
- Cloudflare AI runs the model on Cloudflare infrastructure; it is not a model
  hosted on the user's phone.

## Account and secrets

An eligible account holder must create/manage the Cloudflare account and complete
any provider-required checks. Do not put card details, passwords, OTPs, API tokens,
or the LiveSub secret in GitHub or chat.

After the Worker is deployed, set a long random secret named `LIVESUB_API_KEY`
using the provider's secret-management interface. Use the same secret in the
LiveSub app's server settings. Do not commit the secret.

## Deploy

1. Create a Worker project in the Cloudflare dashboard, or use Wrangler from a
   trusted development environment.
2. Add an AI binding named `AI` to the Worker.
3. Add the secret `LIVESUB_API_KEY`.
4. Deploy the contents of this folder.
5. Test `GET /health` and `POST /translate` over the deployed HTTPS URL.
6. In LiveSub, set the server endpoint to the Worker base URL and enter the
   matching private API key.

The repository includes `wrangler.toml` with the AI binding declaration.

## API contract

- `GET /health` returns `ready: true` after authorization.
- `POST /translate` accepts `text`, `source_language`, `target_language`,
  `recent_context`, and `glossary`.
- The response contains `translated_text`, matching the current Android client.

## Official references

- Workers AI model: https://developers.cloudflare.com/workers-ai/models/m2m100-1.2b/
- Workers AI pricing: https://developers.cloudflare.com/workers-ai/platform/pricing/
- Workers limits: https://developers.cloudflare.com/workers/platform/limits/
