# Scene Description for Visually Impaired Users

My undergraduate final-year project at Gujarat Technological University (2017–2018).

The system described a scene aloud for a person who cannot see it. The user points a camera at what is in front of them, the system recognizes the scene, and a spoken description is played back.

It was built as an Android app.

The idea was simple: a ranked list of results is built for a screen. A person who is listening needs one clear sentence built for an ear.

This project is where my interest in accessibility started. It later grew into my position paper, "Ability Assumptions and Competing Priorities in Digital Work Infrastructure" (ACM CSCW 2026 Workshop).

A note on limits: the system was not tested with blind users at the time. That gap is part of what my later work is about.

## About the code

The original code from 2017–18 is not kept.
The code in this repository is a replication, written in 2026, following the original design as closely as I remember it: camera input, scene recognition, and a spoken description through text-to-speech.
It is a recreation of the project, not the original source.

The app uses CameraX for the camera and Android text-to-speech for the spoken description.
For recognition it sends the photo to Google's Gemini vision model, which reads the whole scene and writes a short description meant to be heard.
That model is a modern stand-in. Nothing like it was available to me in 2017.
If there is no Gemini key or no connection, the app falls back to on-device ML Kit image labeling.
