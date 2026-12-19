# Admissions Office AI Workbench technical report

## Summary

The Admissions Office AI Workbench is a JavaFX desktop application that loads an Excel workbook into SQLite and lets an admissions officer question the rows in plain English. A 1.5 billion parameter open weight language model runs inside the application through llama.cpp, writes the SQL and the application runs it. Every change to the data is held behind a confirmation that the application decides from the SQL statement itself, never from the model. The report reviews the related work, describes the import, the model pipeline, the write gate, the batch cleaning, the analysis tools and the PowerPoint export, shows the interface, explains how the system was tested, and states the limits.

## Problem and scope

An admissions office keeps its application data in workbooks with one sheet per intake. Questions such as how many applicants came from a country, or how two intakes compare by programme, are answered by hand with filters and pivot tables. The office cannot send the data to a hosted model, because the rows are applicants' personal details. The workbench keeps the model on the same machine as the data. It needs no API key, works without a network after the first launch, and runs on Windows, macOS and Linux from one self contained jar.

:::wide
| Requirement | How the application meets it |
|---|---|
| Read the office workbooks | Apache POI [10] for `.xlsx` and `.xls`, Commons CSV for `.csv` |
| Query the rows in plain English | Qwen2.5 1.5B Instruct [1] through llama.cpp [7], SQL executed on SQLite |
| Never change data by accident | A statement inspection gate with a row preview and a typed confirmation |
| Produce office output | Excel reports from the analysis tools and a PowerPoint deck from the dashboard |
| Run on office machines | Java 21 and JavaFX 21 in a single jar of about 65 MB, the model at about 1 GB |
| Keep the data on the machine | Inference on the CPU, one network request for the model download and nothing else |
:::

## Literature review

Small open weight language models made on premise assistants practical. The Qwen2.5 family was released from 0.5 to 72 billion parameters with instruction tuned variants, and its technical report documents that the smaller members follow chat templates and produce structured output reliably when the prompt is explicit [1]. Running such a model on an office laptop needs two more pieces. Dettmers and Zettlemoyer showed that 4 bit quantisation of a language model loses little accuracy while cutting memory fourfold [6], and llama.cpp turned that into a practical format with the GGUF container and its k quantisation schemes [7]. Surveys of efficient inference place quantisation and CPU execution as the first choices for a device without a discrete GPU [9]. The workbench uses the Q4_K_M quantisation of Qwen2.5 1.5B for exactly these reasons.

Turning a question into SQL is an old problem that language models changed but did not solve. The Spider benchmark established that cross domain text to SQL is harder than in domain generation, because the model has to read a schema it has never seen [2]. Rajkumar and colleagues measured off the shelf models on Spider and showed that what the prompt says about the schema decides whether the generated SQL even runs [3]. Two design choices in the workbench follow from that work. The prompt lists every table with its row count and its exact column names, and the few shot examples are built from the first imported table so they name tables and columns that exist. The syntax rules in the prompt, no database prefix, double quotes around names with spaces, exist because a small model copies the shape it is shown.

Letting a model call an external tool instead of answering from memory is the pattern behind ReAct and Toolformer, where the model alternates between reasoning and actions and reads the observation back [4], [5]. The workbench applies the pattern in its simplest form. The model writes a statement, SQLite returns rows or an error, and an error goes back into the prompt for one repair turn. The loop is capped at one repair because a small model tends to repeat a failed shape.

Consequential actions need a human in the loop. The guidelines for human and AI interaction of Amershi and colleagues call for systems that make their capabilities clear, support efficient correction and show the consequences of an action before it happens [11]. The write gate implements the third guideline directly, since the preview of affected rows is shown before the statement runs. The model's own request for confirmation is never trusted, which is the first guideline applied in reverse, since a small model's statement of what it intends is itself unreliable. The application's own writes follow the OWASP guidance on parameterised queries [8]. The model's statement is executed as written after inspection, and that difference is recorded as a limit.

:::wide
| Line of work | Finding that shaped the workbench | Where it appears |
|---|---|---|
| Open weight small models [1], quantisation [6], CPU inference [7], [9] | A 1.5B model at 4 bits runs on an office laptop | Qwen2.5 Q4_K_M through llama.cpp |
| Text to SQL benchmarks [2], [3] | The schema in the prompt decides whether the SQL runs | Schema section, few shot examples, syntax rules |
| Tool use [4], [5] | Act, observe, repair, with a capped loop | One repair turn with the error and the table list |
| Human and AI interaction [11] | Show consequences before an action | Row preview before any write |
| Query safety [8] | Parameterised statements for application writes | `saveCellEdits`, cleaning batches |
:::

## Architecture

The application follows the model, view, controller pattern with FXML views and one shared stylesheet. A `MultiSheetModel` holds the imported sheets and a `FilterStateRegistry` remembers the filters per sheet. Controllers own one window each and the services do the work. Long operations run on background threads through a `BackgroundExecutor`, and inputs are disabled while a task runs so the window never freezes on a large sheet.

:::wide
![Views call controllers, controllers use the model and the services, and every read or write reaches SQLite through the DatabaseManager. The language model runs locally and sends SQL through the write gate.](figures/amt-architecture.png){w=170}

| Layer | Main classes | Responsibility |
|---|---|---|
| Views | Ten FXML files under `src/main/resources` | Main table, AI chat, dashboard, charts, four tool windows and the drill down |
| Controllers | `DataController`, `AiChatController`, `DashboardController`, tool controllers | Window state and user actions |
| Model | `AppDataModel`, `MultiSheetModel`, `FilterStateRegistry` | Sheets, rows and filters in memory |
| Database | `DatabaseManager`, `DatabaseSetupService` | SQLite with WAL, one table per sheet |
| Services | Excel, import, presets, AI, tools, dashboard export | Every operation that touches files, the database or the model |
:::

The build is Maven with the JavaFX Maven plugin. The shaded jar bundles the JavaFX natives for Windows, macOS and Linux together with every dependency, which is why the download is one file. The launcher fetches the model on first launch and shows a progress bar.

## Workbook import

The import reads `.xlsx` files through `XSSFWorkbook` and `.xls` files through `HSSFWorkbook`, and `.csv` files through the Commons CSV parser. Sheets named `FY data` and `UGPG data` are read when they exist, because the office workbooks carry those names and the analysis tools depend on them. Any other workbook has all of its visible sheets imported. Each sheet becomes one SQLite table named after the sheet, with the header row as column names made unique, and every table gains an `_row_id` column as an autoincrement primary key. That key is what every later edit and every cleaning batch use to address a row, so a sort or a filter in the grid never changes which row an update touches.

The database is opened with foreign keys on, write ahead logging, synchronous set to normal, a memory temp store and a cache of ten thousand pages. A cell edit in the grid goes through `DataController.saveCellEdits`, which runs parameterised updates and refreshes the model from the result [8]. The import loads a whole workbook into memory. That is fine for the office sheets and it is the first thing to change for a workbook with hundreds of thousands of rows.

:::wide
![The main window. Each card opens one of the analysis tools and the tabs above switch between the data grid, the AI Review, the dashboard and the charts. Rendered headlessly without a window frame.](figures/MainView.png)

![The data view with an imported sheet as an editable grid. A cell edit goes to SQLite at once.](figures/DataView.png)
:::

## The language model

The model is `Qwen2.5-1.5B-Instruct` in the Q4_K_M GGUF format, about 1 GB, downloaded once from the Hugging Face CDN into an `app_models` folder next to the jar. It loads in the background with a context of 8192 tokens, a batch of 512 and a thread count of half the available processors with a floor of four. The context is not thread safe, so every inference call is serialised on one lock. Temperature is 0.1 so the same question tends to produce the same SQL.

The prompt follows the model's chat template. The system message states the behaviour rules, answers come in plain English followed by the SQL that produced them, selects run without a confirmation, and only an explicit update, change, fix or correct may ask for one. It lists the SQL syntax rules, table names without a database prefix, exact column names and double quotes around names with spaces. The schema section lists every imported table with its row count and its columns, and the few shot examples are built from the first imported table and two of its real columns, so the examples name tables and columns that exist [3]. The application then extracts the SQL from the model's reply and runs it.

| Prompt section | What it tells the model |
|---|---|
| Behaviour rules | Plain English first, then the SQL, selects run at once, only an explicit change request may ask for confirmation |
| SQL syntax rules | No database prefix, exact column names, double quotes around names with spaces, single quotes for values |
| Schema | Every table with its row count and its columns |
| Few shot examples | A select and a write from the first imported table, in the response format expected |
| Session history | The previous turns of the conversation, within the context window |

When a statement fails the model gets one repair round. The failed SQL, the error message and the list of valid table names go back in, and a second failure returns the error to the user. Jackson parses the model's JSON replies in the cleaning pipeline. Any reply that does not parse counts as a failure and is never guessed at.

## The write gate

The model's own marker is never trusted. The prompt asks it to answer a write request with a `CONFIRM_UPDATE` line, and the application ignores that line. Instead `isWriteStatement` inspects the SQL. A statement that starts with UPDATE, INSERT, DELETE, ALTER, DROP, CREATE, REPLACE, ATTACH or DETACH is a write. A statement that starts with WITH and ends in an update, insert or delete after the closing bracket is a write too, because the model sometimes writes a common table expression in front of a change.

| Statement shape | Classified as | What happens |
|---|---|---|
| `SELECT` and `WITH ... SELECT` | Read | Runs at once, rows shown |
| `UPDATE`, `INSERT`, `DELETE`, `REPLACE` | Write | Rows previewed, waits for a confirmation |
| `ALTER`, `DROP`, `CREATE`, `ATTACH`, `DETACH` | Write | Rows previewed, waits for a confirmation |
| `WITH ... UPDATE` or `WITH ... DELETE` | Write | Same as a plain write |
| Anything the list does not name | Read | Runs at once, recorded as a limit |

:::wide
![The SQL text decides between a read and a write. A write previews its rows and waits for a confirmation word before it executes, and a failed statement gets one repair round.](figures/amt-gate.png){w=170}
:::

A write never runs at once. The application previews the affected rows and waits. The next user message is checked for a confirmation, and only then does the statement execute. The acceptance test is deliberately loose. Any message that contains yes, confirm, apply, proceed, do it, go ahead, ok, sure or yeah counts, and a message that reads as a cancellation releases the pending statement. That keeps a non technical user from having to type an exact phrase, and it is the one place where the gate is weaker than the README suggests.

:::wide
![The AI Review tab. The chat shows the plain English answer and the SQL that produced it, and the model status reads Online when the model is loaded.](figures/AiChatView.png)
:::

## Batch cleaning

Cleaning a column works in batches of twenty rows. The header name decides the type, and the types cover names, countries, phone numbers, identity card numbers, addresses and emails. The prompt for the type is built once and reused, and each batch is sent as a numbered list of values so the reply maps back to rows by position. The parser reads the reply as JSON and checks the count against the batch, which is what an earlier string split got wrong when an address contained a delimiter.

Every change is kept with its original value and its cleaned value, so the run can be reported and audited. The Stop button ends the run after the current batch. Cleaned values are written to SQLite through the same `saveCellEdits` path as a grid edit, keyed by `_row_id`. The batch size is selectable and defaults to twenty, and since the December 2026 refactor the clean buttons are disabled while the model is offline.

## Analysis tools

:::wide
| Tool | What it does | Output |
|---|---|---|
| Country Analyser | Ranks countries by application count in the two office sheets | Excel report, a drill down by course with offers and acceptances |
| Region Analyser | Compares two application years across Foundation and UGPG programmes | Excel report |
| Region Mass Adder | Adds a Region column to many workbooks at once from a country to region mapping | Modified workbooks |
| UA List Updater | Rebuilds the unconditional offer lists for an intake, with presets from the clock | Excel lists |
| Dashboard | Pivot tables, bar charts and pie charts from presets, reorderable and renamable | PowerPoint with one slide per item |
:::

The Country Analyser ranks countries by application count in the `FY data` and `UGPG data` sheets. A double click or Enter on a country opens a drill down window with a course breakdown and the offers and acceptances per course, and the full report exports to Excel. Number columns sort as numbers and Load and Clear lock while an analysis runs.

The Region Analyser compares two application years across Foundation and UGPG programmes. Both year fields must hold four digits before the report button enables, duplicate files are rejected, and the export uses the years of the last analysis, not whatever the fields hold at export time. The Region Mass Adder adds a Region column to many workbooks at once from a country to region mapping and exports the modified files. The UA List Updater rebuilds the unconditional offer lists for an intake, and its intake presets come from the clock rather than a hard coded year.

Each tool window runs its file reading, analysis and export on a background thread. Generate buttons replace the earlier behaviour that regenerated on every keystroke in a year or intake field. A result or an error replaces the status text when the work finishes, and the windows carry no Close button of their own because the window frame already has one.

:::wide
![The Country Analyser window with the ranking table and the full report export. A double click on a country opens the course drill down.](figures/CountryAnalyserView.png)

![The Region Analyser with the two year fields, the programme split and the Generate Report button that enables once both years are valid.](figures/RegionAnalyserView.png)
:::

## Dashboard and PowerPoint export

The dashboard holds pivot tables, bar charts and pie charts that the user adds from presets. A preset names a sheet, a group column, a value column and an aggregation such as a sum or a count, and the pivot service aggregates the rows. Grouped columns are flattened into one column per group so a preset card shows numbers instead of empty headers. The user can move each card up or down and rename it.

The export writes a `.pptx` file through Apache POI's `XMLSlideShow` with one slide per dashboard item [10]. Each JavaFX node is rendered to a PNG through a snapshot on the FX thread with a timeout, and the picture is placed on the slide at the card's own size. The charts reach PowerPoint as pictures and not as editable chart objects. The export is disabled while the dashboard is empty or an export is running.

![The Charts view with the preset pane, the pivot table and the bar and pie charts. Colours come from the shared stylesheet.](figures/ChartView.png){w=82}

## Testing

The repository has no unit test suite in the usual sense and the testing that exists is shaped around the model. `LlmSmokeTest` runs headless with the real model file in `app_models`. It imports a synthetic workbook into SQLite. It checks that a plain English question produces and runs SQL. It checks that an update request waits for a confirmation. It cleans a messy five row address column and checks that every row is still in place. It then applies the confirmed update and counts the changed rows. Eight checks print PASS or FAIL and the process exits with code zero only when all pass.

| Smoke test check | What it proves |
|---|---|
| Model loaded | The real GGUF file loads through llama.cpp |
| Excel ingest | The synthetic workbook imported its sheets into SQLite |
| Row count | The imported table holds rows |
| Chat generated and ran SQL | A plain English question produced an executable statement |
| Update gated | A write request waited for a confirmation |
| Cleaning completed | Every row of the messy column was processed |
| Row aligned cleaning | Cleaned values map back to their rows through the JSON parser |
| Confirmed update applied | The typed confirmation changed the expected rows |

The user interface is checked without a display. JavaFX runs headless under the Monocle glass implementation with software rendering, and a small loader opens each of the ten FXML views in turn so a broken view fails before a user sees it. The December 2026 refactor was verified that way, with both Maven targets `package` and `test-compile` green after every group of changes, and the figures in this report were rendered by the same headless path. A screenshot harness in the test tree captures the running windows on a machine that has a display.

## Security and privacy

The model runs on the user's machine and the data never leaves it. The only network request is the one time model download. SQL from the model is executed by SQLite with the statement inspected first, and the application's own writes use parameterised statements [8]. The gate is a prefix check and not a SQL parser, so a write hidden behind a syntax the check does not list would not be caught. The application sends the extracted statement to SQLite as one string through JDBC. Whether the driver runs a second statement hidden after a semicolon in that string was not tested, and it belongs in the next round of the smoke test.

## Performance and limits

The model has 1.5 billion parameters. It is small, and it sometimes answers in prose instead of SQL or emits the wrong marker, which is why the application validates the statement and never the reply. A large column takes many batches, which is why cleaning runs in the background with a Stop button that asks before it ends a run. The context of 8192 tokens bounds the schema and the batch the model can see.

## Known limitations and next steps

Charts export as pictures and not as live chart objects. The workbook is loaded whole into memory. The confirmation phrase is loose. The few shot examples come from the first table, so questions about later tables rely on the schema list alone. The next pieces of work follow from the limits. A retrieval step would hand the model the relevant rows instead of asking it to write SQL over the whole table. A streaming reader would cope with large sheets. A stricter confirmation would ask for an exact phrase, and a SQL parser in place of the prefix check would stop a write from hiding behind an unlisted syntax.

## References

1. Yang, A., Yang, B., Zhang, B., Hui, B., Zheng, B., Yu, B., Li, C., Liu, D., Huang, F., et al. (2024). Qwen2.5 technical report. arXiv 2412.15115.
2. Yu, T., Zhang, R., Yang, K., Yasunaga, M., Wang, D., Li, Z., Ma, J., Li, I., Yao, Q., Roman, S., Zhang, Z., Radev, D. (2018). Spider. A large-scale human-labeled dataset for complex and cross-domain semantic parsing and text-to-SQL task. Proceedings of the 2018 Conference on Empirical Methods in Natural Language Processing, 3911–3921.
3. Rajkumar, R., Li, X., Vinyals, O. (2022). Evaluating the text-to-SQL capabilities of large language models. arXiv 2204.08591.
4. Yao, S., Zhao, J., Yu, D., Du, N., Shafran, I., Narasimhan, K., Cao, Y. (2023). ReAct. Synergizing reasoning and acting in language models. International Conference on Learning Representations.
5. Schick, T., Dwivedi-Yu, J., Dessì, R., Raileanu, R., Lomeli, M., Zettlemoyer, L., Cancedda, N., Scialom, T. (2023). Toolformer. Language models can teach themselves to use tools. Advances in Neural Information Processing Systems, 36, 68539–68551.
6. Dettmers, T., Zettlemoyer, L. (2023). The case for 4-bit precision. k-bit inference scaling laws for large language models. Proceedings of the 40th International Conference on Machine Learning, 7750–7774.
7. Gerganov, G. (2023). llama.cpp. LLM inference in C and C++. https://github.com/ggerganov/llama.cpp.
8. OWASP Foundation (2024). SQL Injection Prevention Cheat Sheet. OWASP Cheat Sheet Series. https://cheatsheetseries.owasp.org.
9. Zhou, Z., Ning, X., Hong, K., Fu, T., Zhang, J., Fu, X., de Vreede, L. P., Chen, A. Y., Tian, F. (2024). A survey on efficient inference for large language models. arXiv 2404.14294.
10. Apache Software Foundation (2024). Apache POI. The Java API for Microsoft Documents. https://poi.apache.org.
11. Amershi, S., Weld, D., Vorvoreanu, M., Fourney, A., Nushi, B., Collisson, P., Suh, J., Iqbal, S., Bennett, P. N., Inkpen, K., Kikin-Gil, K., Teevan, J., Kiesler, E., Horvitz, E. (2019). Guidelines for human-AI interaction. Proceedings of the 2019 CHI Conference on Human Factors in Computing Systems, 1–13.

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
