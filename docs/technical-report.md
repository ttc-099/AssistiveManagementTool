# Admissions Office AI Workbench technical report

## Summary

The Admissions Office AI Workbench is a JavaFX desktop application that loads an Excel workbook into SQLite and lets an admissions officer question the rows in plain English. A 1.5 billion parameter language model runs inside the application through llama.cpp, writes the SQL and the application runs it. Every change to the data is held behind a confirmation that the application decides from the SQL statement itself, never from the model. The report describes the import, the model pipeline, the write gate, the batch cleaning, the analysis tools, the PowerPoint export, the testing and the limits.

## Problem and scope

An admissions office keeps its application data in workbooks with one sheet per intake. Questions such as how many applicants came from a country, or how two intakes compare by programme, are answered by hand with filters and pivot tables. The office cannot send the data to a hosted model, because the rows are applicants' personal details. The workbench keeps the model on the same machine as the data. It needs no API key, works without a network after the first launch, and runs on Windows, macOS and Linux from one self contained jar.

| Requirement | How the application meets it |
|---|---|
| Read the office workbooks | Apache POI for `.xlsx` and `.xls`, Commons CSV for `.csv` |
| Query the rows in plain English | Qwen2.5 1.5B Instruct through llama.cpp, SQL executed on SQLite |
| Never change data by accident | A statement inspection gate with a row preview and a typed confirmation |
| Produce office output | Excel reports from the analysis tools and a PowerPoint deck from the dashboard |
| Run on office machines | Java 21 and JavaFX 21 in a single jar of about 65 MB, the model at about 1 GB |

## Architecture

The application follows the model, view, controller pattern with FXML views and one shared stylesheet. A `MultiSheetModel` holds the imported sheets and a `FilterStateRegistry` remembers the filters per sheet. Controllers own one window each and the services do the work. Long operations run on background threads through a `BackgroundExecutor`, and inputs are disabled while a task runs so the window never freezes on a large sheet.

| Layer | Main classes | Responsibility |
|---|---|---|
| Views | Ten FXML files under `src/main/resources` | Main table, AI chat, dashboard, charts, four tool windows and the drill down |
| Controllers | `DataController`, `AiChatController`, `DashboardController`, tool controllers | Window state and user actions |
| Model | `AppDataModel`, `MultiSheetModel`, `FilterStateRegistry` | Sheets, rows and filters in memory |
| Database | `DatabaseManager`, `DatabaseSetupService` | SQLite with WAL, one table per sheet |
| Services | Excel, import, presets, AI, tools, dashboard export | Every operation that touches files, the database or the model |

The build is Maven with the JavaFX Maven plugin. The shaded jar bundles the JavaFX natives for Windows, macOS and Linux together with every dependency, which is why the download is one file. The launcher fetches the model on first launch and shows a progress bar.

## Workbook import

The import reads `.xlsx` files through `XSSFWorkbook` and `.xls` files through `HSSFWorkbook`, and `.csv` files through the Commons CSV parser. Sheets named `FY data` and `UGPG data` are read when they exist, because the office workbooks carry those names and the analysis tools depend on them. Any other workbook has all of its visible sheets imported. Each sheet becomes one SQLite table named after the sheet, with the header row as column names made unique, and every table gains an `_row_id` column as an autoincrement primary key. That key is what every later edit and every cleaning batch use to address a row, so a sort or a filter in the grid never changes which row an update touches.

The database is opened with foreign keys on, write ahead logging, synchronous set to normal, a memory temp store and a cache of ten thousand pages. A cell edit in the grid goes through `DataController.saveCellEdits`, which runs parameterised updates on the FX thread and refreshes the model from the result. The import loads a whole workbook into memory. That is fine for the office sheets and it is the first thing to change for a workbook with hundreds of thousands of rows.

## The language model

The model is `Qwen2.5-1.5B-Instruct` in the Q4_K_M GGUF format, about 1 GB, downloaded once from the Hugging Face CDN into an `app_models` folder next to the jar. It loads in the background with a context of 8192 tokens, a batch of 512 and a thread count of half the available processors with a floor of four. The context is not thread safe, so every inference call is serialised on one lock. Temperature is 0.1 so the same question tends to produce the same SQL.

The prompt follows the model's chat template. The system message states the behaviour rules, answers come in plain English followed by the SQL that produced them, selects run without a confirmation, and only an explicit update, change, fix or correct may ask for one. It lists the SQL syntax rules, table names without a database prefix, exact column names and double quotes around names with spaces. The schema section lists every imported table with its row count and its columns, and the few shot examples are built from the first imported table and two of its real columns, so the examples name tables and columns that exist. The application then extracts the SQL from the model's reply and runs it.

When a statement fails the model gets one repair round. The failed SQL, the error message and the list of valid table names go back in, and a second failure returns the error to the user. Jackson parses the model's JSON replies in the cleaning pipeline. Any reply that does not parse counts as a failure and is never guessed at.

## The write gate

The model's own marker is never trusted. The prompt asks it to answer a write request with a `CONFIRM_UPDATE` line, and the application ignores that line. Instead `isWriteStatement` inspects the SQL. A statement that starts with UPDATE, INSERT, DELETE, ALTER, DROP, CREATE, REPLACE, ATTACH or DETACH is a write. A statement that starts with WITH and ends in an update, insert or delete after the closing bracket is a write too, because the model sometimes writes a common table expression in front of a change.

A write never runs at once. The application previews the affected rows and waits. The next user message is checked for a confirmation, and only then does the statement execute. The acceptance test is deliberately loose. Any message that contains yes, confirm, apply, proceed, do it, go ahead, ok, sure or yeah counts, and a message that reads as a cancellation releases the pending statement. That keeps a non technical user from having to type an exact phrase, and it is the one place where the gate is weaker than the README suggests.

## Batch cleaning

Cleaning a column works in batches of twenty rows. The header name decides the type, and the types cover names, countries, phone numbers, identity card numbers, addresses and emails. The prompt for the type is built once and reused, and each batch is sent as a numbered list of values so the reply maps back to rows by position. The parser reads the reply as JSON and checks the count against the batch, which is what an earlier string split got wrong when an address contained a delimiter.

Every change is kept with its original value and its cleaned value, so the run can be reported and audited. The Stop button ends the run after the current batch. Cleaned values are written to SQLite through the same `saveCellEdits` path as a grid edit, keyed by `_row_id`. The batch size is selectable and defaults to twenty, and since the December 2026 refactor the clean buttons are disabled while the model is offline.

## Analysis tools

The Country Analyser ranks countries by application count in the `FY data` and `UGPG data` sheets. A double click or Enter on a country opens a drill down window with a course breakdown and the offers and acceptances per course, and the full report exports to Excel. Number columns sort as numbers and Load and Clear lock while an analysis runs.

The Region Analyser compares two application years across Foundation and UGPG programmes. Both year fields must hold four digits before the report button enables, duplicate files are rejected, and the export uses the years of the last analysis, not whatever the fields hold at export time. The Region Mass Adder adds a Region column to many workbooks at once from a country to region mapping and exports the modified files. The UA List Updater rebuilds the unconditional offer lists for an intake, and its intake presets come from the clock rather than a hard coded year.

Each tool window runs its file reading, analysis and export on a background thread. Generate buttons replace the earlier behaviour that regenerated on every keystroke in a year or intake field. A result or an error replaces the status text when the work finishes, and the windows carry no Close button of their own because the window frame already has one.

## Dashboard and PowerPoint export

The dashboard holds pivot tables, bar charts and pie charts that the user adds from presets. A preset names a sheet, a category column and a value column, and the pivot service aggregates the rows. Grouped columns are flattened into one column per group so a preset card shows numbers instead of empty headers. The user can move each card up or down and rename it.

The export writes a `.pptx` file through Apache POI's `XMLSlideShow` with one slide per dashboard item. Each JavaFX node is rendered to a PNG through a snapshot on the FX thread with a timeout, and the picture is placed on the slide at the card's own size. The charts reach PowerPoint as pictures and not as editable chart objects. The export is disabled while the dashboard is empty or an export is running.

## Testing

The repository has no unit test suite in the usual sense and the testing that exists is shaped around the model. `LlmSmokeTest` runs headless with the real model file in `app_models`. It imports a synthetic workbook into SQLite. It checks that a plain English question produces and runs SQL. It checks that an update request waits for a confirmation. It cleans a messy five row address column and checks that every row is still in place. It then applies the confirmed update and counts the changed rows. Eight checks print PASS or FAIL and the process exits with code zero only when all pass.

The user interface is checked without a display. JavaFX runs headless under the Monocle glass implementation with software rendering, and a small loader opens each of the ten FXML views in turn so a broken view fails before a user sees it. The December 2026 refactor was verified that way, with both Maven targets `package` and `test-compile` green after every group of changes. A screenshot harness in the test tree captures the running windows on a machine that has a display.

## Security and privacy

The model runs on the user's machine and the data never leaves it. The only network request is the one time model download. SQL from the model is executed by SQLite with the statement inspected first, and the application's own writes use parameterised statements. The gate is a prefix check and not a SQL parser, so a write hidden behind a syntax the check does not list would not be caught. The application sends the extracted statement to SQLite as one string through JDBC. Whether the driver runs a second statement hidden after a semicolon in that string was not tested, and it belongs in the next round of the smoke test.

## Performance and limits

The model has 1.5 billion parameters. It is small, and it sometimes answers in prose instead of SQL or emits the wrong marker, which is why the application validates the statement and never the reply. A large column takes many batches, which is why cleaning runs in the background with a Stop button that asks before it ends a run. The context of 8192 tokens bounds the schema and the batch the model can see.

## Known limitations and next steps

Charts export as pictures and not as live chart objects. The workbook is loaded whole into memory. The confirmation phrase is loose. The few shot examples come from the first table, so questions about later tables rely on the schema list alone. The next pieces of work are a retrieval step that hands the model the relevant rows instead of asking it to write SQL over the whole table, a streaming reader for large sheets, and a stricter confirmation that asks for an exact phrase.

## Repository map

| Path | Contents |
|---|---|
| `pom.xml` | Java 21, JavaFX 21, POI 5.2.5, ControlsFX, sqlite-jdbc, Jackson, the llama.cpp bindings |
| `src/main/java/com/example/app/controller` | One controller per window |
| `src/main/java/com/example/app/service` | Excel, import, presets, AI, analysis tools and the PPTX export |
| `src/main/java/com/example/app/db` | SQLite connection and the table builder |
| `src/main/resources` | Ten FXML views, the stylesheet and the country list |
| `src/test/java` | The model smoke test and the screenshot harness |
| `dist/` | The start scripts for Windows, macOS and Linux |
