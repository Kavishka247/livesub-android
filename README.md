---
title: LiveSub Translation API
emoji: "💬"
colorFrom: blue
colorTo: purple
sdk: docker
app_port: 7860
pinned: false
---

# LiveSub Translation API

Private multilingual translation API for the LiveSub Android app.

## Configuration

In Space **Settings → Variables and secrets**, add a secret named `LIVESUB_API_KEY`.
Use the same private value in LiveSub's server settings. Never publish the key.

The model downloads on first startup. Initial startup can take several minutes.
This Space uses CPU inference and may sleep when idle on free hardware.
