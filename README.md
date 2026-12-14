# Face Recognition Attendance Management

[![Face Recognition Attendance Management workflow](docs/flow.svg)](docs/walkthrough.mp4)

[Watch the 32-second walkthrough](docs/walkthrough.mp4) · [Run locally](#run-locally) · [Guided tour](docs/WALKTHROUGH.md) · [Setup and architecture](docs/SETUP.md)

## What should a second scan count for?

The phone submits an enrollment or a visit. The service matches a face against an enrolled profile, then checks the visit time, campus distance and existing entries. The demo starts with a fictional match and lets you change the rules one input at a time.

## Run locally

From the repository root, run this command with Python 3.10 or later.

```sh
python -m http.server 8080 --bind 127.0.0.1
```

Open [the interactive demo](http://127.0.0.1:8080/demo/). Keep the 08:00 arrival and compare **10:59**, **11:00** and **14:00**. The result changes from too early to half credit to full credit.

The standalone example and its tests also work without third-party packages.

```sh
python example.py
python -m unittest -v test_example
```

## Screen tour

<p align="center">
  <img alt="Dashboard illustration" width="23%" src="demo/assets/projects/smart-attendance/02-dashboard.svg" />
  <img alt="Pin illustration" width="23%" src="demo/assets/projects/smart-attendance/04-pin.svg" />
  <img alt="Scan illustration" width="23%" src="demo/assets/projects/smart-attendance/05-scan.svg" />
</p>

The gallery uses reconstructed interfaces and sample states. Open **Tour screens** in the demo for the full sequence and use the arrow keys to move between screens.

## Code and architecture

| Path | What to look for |
| --- | --- |
| [demo/index.html](demo/index.html) | Interactive case study, local scenario controls and visual walkthrough |
| [android/app/src/main](android/app/src/main) | Native screens, app resources and network client |
| [backend/app.py](backend/app.py) | Flask handlers and application logic |
| [example.py](example.py) | Standalone example of one decision in the project |
| [test_example.py](test_example.py) | Boundary and behavior tests |
| [Architecture diagrams](demo/assets/projects/smart-attendance) | Original design views, including earlier prototype features |

The shared version excludes enrollment photos, location records, student data and trained biometric models. Use fictional inputs for the demo.

[Integration guide](docs/SETUP.md) · [Security and data](SECURITY.md) · [Portfolio](https://github.com/sai-charan-tech/portfolio) · [J. Sai Charan Teja](https://github.com/sai-charan-tech)
