# AssistiveManagementTool

AssistiveManagementTool is a JavaFX desktop app for a university admissions office. It loads an Excel workbook into a SQLite database, and an offline AI assistant then answers questions about the rows in plain English and runs the SQL it writes. The model runs inside the app on your own machine, so nothing is sent to a cloud service and no API key is needed.

## Start here

| | |
|---|---|
| Download | [AssistiveManagementTool-Setup-v1.0.0.zip](https://github.com/ttc-099/AssistiveManagementTool/releases/download/v1.0.0/AssistiveManagementTool-Setup-v1.0.0.zip), about 60 MB, unzip and run |
| In one line | An offline AI assistant over your admissions spreadsheets, with every data change held behind your confirmation |
| Built with | Java 21, JavaFX 21, Apache POI, SQLite and llama.cpp with Qwen2.5-1.5B-Instruct |

## What it does

1. Import the workbook. The app opens `.xlsx`, `.xls` and `.csv` files. Sheets named `FY data` and `UGPG data` are read when they exist, and any other workbook has all of its visible sheets imported. Each sheet becomes its own SQLite table.
2. Ask the agent a question in plain English. Qwen2.5-1.5B-Instruct writes the SQL and the app runs it on SQLite. The AI Review tab shows the rows.
3. Gate every change behind a confirmation. The app inspects the SQL statement itself and ignores the model's own marker. An UPDATE, INSERT, DELETE or any other write statement shows a preview of the affected rows first, and it only runs after you type "Yes, apply changes". A write that the question never asked for is refused.
4. Clean a column in batches. Pick a column and the app detects its type from the header, then the model rewrites each value to a consistent form for names, countries, phone numbers, NRIC, addresses and emails. Every change is logged with its original and cleaned value, and the Stop button ends the run part way through.
5. Analyse by country and region. The Country Analyser ranks countries by application count in the `FY data` and `UGPG data` sheets, and a double-click on a country breaks it down by course with offers and acceptances. The Region Analyser compares two application years across Foundation and UGPG programmes. Both tools export their reports to Excel.
6. Add a Region column to many workbooks at once. The Region Mass Adder fills it from a country-to-region mapping and exports the modified files.
7. Export charts to PowerPoint. Add a pivot table, bar chart or pie chart to the Dashboard, then export the dashboard to a `.pptx` file with one slide per item.

<!-- ## The screens -->

<!-- | | | -->
<!-- |---|---| -->
<!-- | ![Table view](docs/screenshots/1-table.png) **Table.** The imported workbook as an editable grid — the Data tab everything else reads from. | ![AI chat](docs/screenshots/2-ai-chat.png) **AI Review.** Ask questions about the data in plain English; the offline Qwen agent writes and runs the SQL, and gates any change behind your confirmation. | -->
<!-- | ![Dashboard](docs/screenshots/3-dashboard.png) **Dashboard.** Charts over the imported data, exportable straight to PowerPoint. | ![Tools](docs/screenshots/4-tools.png) **Additional Tools.** Region mass-adder, country/region analysers, and UA list updates. | -->

<!-- *(Screenshots are captured from the running app by `src/test/java/com/example/app/ScreenshotHarness.java` — run `ScreenshotMain` on any machine with the model in `app_models/` and it writes all four to `docs/screenshots/`.)* -->
## Download

[![Download](https://img.shields.io/badge/%E2%AC%87%20Download-Setup_v1.0.0-2ea44f?style=for-the-badge)](https://github.com/ttc-099/AssistiveManagementTool/releases/download/v1.0.0/AssistiveManagementTool-Setup-v1.0.0.zip)

The button downloads the Setup zip for v1.0.0. From there the install takes three steps.

1. Unzip the folder. On Windows, right-click it and choose Extract All.
2. On Windows, double-click `START-WINDOWS.bat`. On macOS or Linux, run `bash start-mac-linux.sh`.
3. The first launch downloads the AI model, about 1 GB, once only, and shows a progress bar. The app then starts.

The only requirement is Java 21 or newer. [Adoptium Temurin](https://adoptium.net) is free. The Setup zip is about 60 MB. The launcher fetches the model from Hugging Face's CDN, so you do not download it by hand.

### Offline / manual install

To set up a machine that has no internet at install time, download both files yourself from the [latest release](https://github.com/ttc-099/AssistiveManagementTool/releases/latest).

- `AssistiveManagementTool-v1.0.0.jar`, the app, about 65 MB, self-contained for Windows, macOS and Linux
- `Qwen2.5-1.5B-Instruct-Q4_K_M.gguf`, the AI model, about 1 GB

Put the model in an `app_models/` folder next to the jar.

```
your-folder/
├── AssistiveManagementTool-v1.0.0.jar
└── app_models/
    └── Qwen2.5-1.5B-Instruct-Q4_K_M.gguf
```

Then run the jar.

```
java -jar AssistiveManagementTool-v1.0.0.jar
```

The model loads in the background on the first launch. The AI Review tab shows Online when it is ready.

## Build from source

```
mvn package
java -jar target/dynamic-pptx-exporter-1.0-SNAPSHOT.jar
```

You need JDK 21. The build produces a single jar that bundles every dependency together with the JavaFX natives for Windows, macOS and Linux.

## Verifying the AI pipeline

A headless smoke test runs the data and AI pipeline without opening the window. It loads the real model and imports a synthetic workbook into SQLite. A plain-English question has to produce and run SQL. An update request has to wait for confirmation, and a messy five-row address column has to come out clean with every row still in place. Run it from the repository root with the model file in `app_models/`. Each of the eight checks prints a PASS or FAIL line, and the process exits with code 0 when all of them pass.

```
mvn test-compile
java -cp target/dynamic-pptx-exporter-1.0-SNAPSHOT.jar:target/test-classes com.example.app.LlmSmokeTest
```

## Tech stack

Java 21 and JavaFX 21 for the desktop interface, Apache POI for the Excel and PowerPoint files, sqlite-jdbc for the database and the de.kherud llama bindings for llama.cpp. The pom also declares LangChain4j and Jackson, and Jackson parses the model's JSON replies.

## Honest limits

The model has 1.5 billion parameters. It is small, and it sometimes emits the wrong marker, so the app inspects the SQL statement itself and never trusts the model's CONFIRM_UPDATE label. When a query fails, the model gets one repair round with the error message and the list of valid tables, and a second failure returns the error to you. Dashboard charts reach PowerPoint as PNG snapshots. They are not editable chart objects in the file. This page has no screenshots yet, because the desktop captures have not been taken.
