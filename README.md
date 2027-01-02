FUA OpenMRS Module
==================

Description
-----------
This module supports Peru SIS Formato Unico de Atencion (FUA) workflows in OpenMRS.

Maven Coordinates
-----------------
Published releases are available from Maven Central under:

    io.github.proyecto-santaclotilde:fua-api
    io.github.proyecto-santaclotilde:fua-omod

Building from Source
--------------------
Use Java 8 or Java 21 and Maven 3.9+. Run `mvn clean verify` to test and
package the module.  The .omod file will be in the omod/target folder.

Alternatively you can add the snippet provided in the [Creating Modules](https://wiki.openmrs.org/x/cAEr) page to your 
omod/pom.xml and use the mvn command:

    mvn package -P deploy-web -D deploy.path="../../openmrs-1.8.x/webapp/src/main/webapp"

It will allow you to deploy any changes to your web 
resources such as jsp or js files without re-installing the module. The deploy path says 
where OpenMRS is deployed.

Running Spotless
----------------
This project uses Spotless for code formatting. Spotless is embedded in the build process, so when you run `mvn clean package`, Spotless will automatically format your code according to the project's style guidelines.

If you want to run Spotless separately, you can use the following Maven commands:

To apply the formatting:

    mvn spotless:apply

This will automatically format your code according to the project's style guidelines. It's recommended to run this command before committing your changes.

To check if your code adheres to the style guidelines without making any changes, you can run:

    mvn spotless:check

If this command reports any violations, you can then run `mvn spotless:apply` to fix them.

Remember, in most cases, you don't need to run these commands separately as Spotless will run automatically during the build process with `mvn clean package`.

Installation
------------
1. Build the module to produce the .omod file.
2. Use the OpenMRS Administration > Manage Modules screen to upload and install the .omod file.

If uploads are not allowed from the web (changable via a runtime property), you can drop the omod
into the ~/.OpenMRS/modules folder.  (Where ~/.OpenMRS is assumed to be the Application 
Data Directory that the running openmrs is currently using.)  After putting the file in there 
simply restart OpenMRS/tomcat and the module will be loaded and started.

Configuration and access for 1.0.90
----------------------------------

Related distribution issue: https://github.com/sihsalus/sihsalus/issues/244.
The configuration and access requirements introduced in 1.0.90 still apply.

All generator calls use the current `fua.generator.headerName` and
`fua.generator.headerValue` global properties through one header builder.
There is no fallback token. Missing, blank, malformed or transport-reserved
headers stop the request before contacting the generator. Configure the secret
through the environment's approved secret-management procedure; never put it in
source, screenshots or request logs. Existing global-property values are retained
on upgrade and must be reviewed before rollout. Removing the packaged default
does not rotate a value already stored in a database.

The module reuses the privilege names already provisioned in `config.xml`:

| Operation | Required FUA privilege |
| --- | --- |
| Lists, individual records, state catalog, render and PDF | `Read Fua` |
| Record generation, record save, format upload and state creation | `Manage Fua` |
| Change a record's state | `Update Fua` |
| Purge a record or state through the legacy form | `Delete Fua` |

Generation and state changes also read existing FUA records/catalog metadata and
require `Read Fua`. Other OpenMRS patient/visit privileges still apply to clinical
generation. No role assignments or duplicate suffixed privileges are created.
Anonymous requests receive 401 and authenticated callers without the operation's
privilege receive 403 before controller work. Service authorization remains in
place for non-HTTP consumers.

Selecting and issuing a request (1.1.2)
---------------------------------------

The inbox and patient chart must send the exact selection from the most recent
listing. The three operations under `/ws/module/fua/solicitudes` take the same
JSON object with `id`, `uuid`, `visitUuid`, `version`, `estadoId` and
`fuaGeneratorUuid`. Send identifiers only. No clinical payload is needed.

- `POST /vista` returns UTF-8 HTML and `POST /pdf` returns the PDF. Both require
  `Read Fua`. The service checks the full visit before and after contacting
  the generator. Only the persisted generator identifier is used for retrieval.
- `PUT /emitir` requires `Read Fua` and `Update Fua`. The viewer requests it
  only after starting a validated PDF download for a pending request. It
  rechecks the selection under a write lock, resolves one active `EMITIDO`
  (or `DESCARGADO`) by name, saves the previous version and increments the
  revision in the same transaction. Success returns HTTP 204. A reprint
  preserves the previous state. This internal event does not prove the file was
  saved, signed by a clinician or accepted by SIS.

A selection must identify the only active request with an active, named state
other than `CANCELADO` or `ANULADO`. A previous cancelled row may coexist if
it has a different document. A stale selection, missing current row, second
current row or shared document returns HTTP 409 without a document. Refresh
the list and refer unresolved cases to Seguros. Never choose by update time.
The generic `estado/update` operation cannot issue a request. A persistence
failure rolls back the status and version history together.

Visit-only callers cannot disambiguate history. The legacy preview, download
and generation routes reject multiple rows or a single closed row with HTTP
409. The first request for an empty visit remains possible. Neither the
physical FUA number nor existing history is rewritten.

Coordinate with the matching frontend. Pause issuance, update the module
first and then the viewer. Check access, both pages of a synthetic FUA, status
and reprint before reopening. Older viewers cannot confirm issuance on this
module. New viewers never fall back to the older visit-only routes. If either
component fails, keep issuance paused while restoring the previous pair
(viewer first) and reconcile any downloads with the FUA lead.

Validation and rollout
----------------------

Run the complete reactor with `mvn --batch-mode --no-transfer-progress clean verify`.
Tests exercise OpenMRS authorization advice, every mapped controller's denial
path, actual header construction in seven generator request flows, changed
configuration, invalid inputs, and SQL commit/rollback in an ephemeral H2 database.
The HTTP transport and all clinical fixtures are synthetic. These tests do not
establish MariaDB, browser, generator-service or deployed clinical acceptance.

PR CI also builds the distribution through its own Dockerfile, retaining its
source/release checksum pins and packaging checks. An ephemeral checkout installs
the candidate FUA archive into the same Maven cache used by the distro build.
The check compares the final image's FUA bytes with the candidate and verifies
module requirements against its packaged Core. It neither starts OpenMRS nor
publishes the image; deployed acceptance remains separate.

Before promoting to QLTY, verify current configured authentication without
disclosing its values, the immutable module/backend images, a recoverable backup,
and a non-administrator FUA test role. Verify list, generate, render, PDF and state
update against a journaled synthetic visit. Confirm both allowed and denied
operations, historical-version preservation and absence of duplicate records.
A merge to main can publish 1.1.2 through the release workflow. Obtain review and
release approval first. Change the distribution pin separately after verifying
the published artifact. The module pull request does not deploy the distribution.

Rollback preserves existing FUA records, versions and global properties. Restoring
the previous module also restores its previous access/configuration behavior; it
does not undo committed data changes or rotate credentials.

Made with love
