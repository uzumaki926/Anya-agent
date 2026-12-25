# Skills — your own commands, as JSON files

Put a small JSON file in the app's private `files/skills/` folder and Anya will use its
steps as the plan — no planner call. This is the same idea as the plugin/skill folders in
Mika and OpenGUI.

```json
{
  "name": "Good night message",
  "triggers": ["good night", "gn", "shubh ratri"],
  "steps": ["WhatsApp kholo", "Riya search karo", "type: Good night", "send karo"]
}

