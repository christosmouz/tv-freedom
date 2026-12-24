# Contributing

The most useful thing you can send is a report from your TV.

## Send a TV report

1. Get the TV's report. On the TV: Settings, This TV, What's on this TV, then open the address it shows on a phone or computer. Or from a computer: `tvf audit -json report.json`.
2. [Open a TV report](../../issues/new/choose). Say which packages you turned off and whether everything still worked.

Read the report before you post it. It lists the model and the preinstalled packages. It holds no address, account or serial number.

## Add to the catalog

The catalog is [installer/internal/known/packages.json](installer/internal/known/packages.json). An entry needs:

- a source someone can check,
- a note in plain words saying what the package does,
- `keep` as its category if turning it off has ever stopped a TV from starting.

## Code

- `installer/` is Go. `go vet ./... && go test ./...` must pass.
- `core/` is Kotlin. `./gradlew :app:assembleDebug` must build, with JDK 17.
- Anything that changes a TV must be undoable, and must say what it did.
- Only public Android mechanisms: no root, no exploits, nothing that needs an unlocked bootloader.

## Security

Please report a security problem privately, through "Report a vulnerability" on this repository, not in a public issue.
