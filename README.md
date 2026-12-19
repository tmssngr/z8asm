# Z8ASM

Z8ASM is a small assembler for the Zilog Z8 processor.

## Building and running

Go 1.25.1 or newer is required.
Build the executable with:

```sh
go build -o z8asm ./cmd/z8asm
```

Then invoke the assembler with:

```sh
./z8asm [options] <input.asm> [...]
```

On Windows, build with `go build -o z8asm.exe ./cmd/z8asm` and run `z8asm.exe [options] <input.asm> [...]`.

Multiple input files are assembled independently.

## Command-line options

| Option            | Meaning                                                                                      |
| ----------------- | -------------------------------------------------------------------------------------------- |
| `--ascii`         | Write a hexadecimal ASCII listing with the `.ascii` suffix.                                  |
| `--bin`           | Write a raw binary file with the `.bin` suffix.                                              |
| `--labels`        | Write global labels with the `.labels` suffix.                                               |
| `--output=<path>` | Request a particular output file or an existing directory; see the current limitation below. |
| `--`              | End option parsing; every following argument is treated as an input file.                    |

If neither `--ascii` nor `--bin` is specified, binary output is enabled. Consequently, `--labels` by itself also writes a binary file.

Without `--output`, each output is written next to its input, replacing the input's final extension. For example, `rom.asm` produces `rom.bin`, `rom.ascii`, and/or `rom.labels`.

The intended `--output` behavior is to require an existing directory for multiple input files or multiple output types; otherwise, it is treated as a single output file.

**Current limitation:** `--output=...` is also added to the input-file list by the current argument parser, so the assembler tries to open it as another input file. Omit `--output` and use the default sibling outputs until this is fixed.

The ASCII listing uses 16 bytes per line and starts its displayed offsets at `0000`. These are output offsets, not necessarily `.org` addresses. The labels file contains global labels only, sorted by address, in the form `XXXX name`.

The binary and ASCII listing contain emitted bytes in source order. `.org` sets assembly addresses but does not insert padding for the origin in either output.

## Source format

Instructions and directives are line-oriented; put each on its own line. A label may precede an instruction on the same line. Directives, mnemonics, and register names are case-insensitive, while label and constant names are case-sensitive.

Work registers are written `r0` through `r15`; work-register pairs use names such as `rr0` and `rr14`. Uppercase `R`/`RR` forms are equivalent. The `#` prefix denotes an immediate operand and `@` denotes an indirect operand.

### Comments

- `;` and `//` start a line comment.
- `/*` starts a block comment, which ends at the next `*/`. Block comments can span lines, but cannot be nested and must be closed.

## Directives

| Directive                         | Behavior                                                                                                                                                                |
| --------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `.const <name> = <value>`         | Defines a constant. The value can be a numeric literal or an earlier constant; forward references are not resolved. Constants can be used in numeric operand positions. |
| `.org <address>`                  | Sets the assembly origin for labels and program-counter calculations. It must be the first emitted command, may appear only once, and the address must fit in 16 bits.  |
| `.data <item> [...]`              | Emits one or more whitespace-separated items. See [Data and literals](#data-and-literals).                                                                              |
| `.align <alignment>, <fill-byte>` | Pads to the next multiple of `alignment` using `fill-byte`. The alignment must be a power of two of at least 2; the fill byte is required.                              |
| `.repeat <count>` ... `.end`      | Repeats the enclosed block `count` times. The count must be greater than 1. Blocks can be nested, but labels inside a repeat block are not allowed.                     |

For example:

```asm
.const RP   = %FD
.const COLS = 40

.org %0800
start:
    ld r0, #COLS
    .align 256, %FF
```

## Data and literals

Numeric literals can be decimal (`40`), binary (`0b0010_1000`, with optional `_` separators), or hexadecimal with a percent prefix (`%28` or `%ABCD`). Character literals contain exactly one character, such as `'A'` or `'\x41'`.

In `.data`, the literal determines the emitted width:

- `%` values with one or two hex digits, binary values, and character literals emit one byte.
- `%` values with more than two hex digits and decimal literals emit two bytes, high byte first. Thus `%ABCD` emits `AB CD`, while decimal `40` emits `00 28`.
- A bare identifier is resolved as a label and emits its 16-bit address, high byte first. It is not a `.const` substitution.

Strings use double quotes and must not be empty. `L"..."` (with an uppercase `L`) emits a one-byte length followed by the string bytes; it permits an empty string and is limited to 255 characters.

String and character literals support these escapes:

| Escape                 | Meaning                                                                                                  |
| ---------------------- | -------------------------------------------------------------------------------------------------------- |
| `\t`, `\n`, `\r`, `\0` | Tab, newline, carriage return, and NUL.                                                                  |
| `\xHH`                 | A hexadecimal value; one or more hex digits are accepted.                                                |
| `\\`, `\"`, `\'`       | Backslash, double quote, and single quote. A backslash before any other character quotes that character. |

Characters are converted to bytes by taking their low 8 bits; use ASCII source text for portable output. Literal strings cannot contain line breaks.

For example, this emits `46 AB CD 4F 4B 02 78 79`:

```asm
.data %46 %ABCD "OK" L"xy"
```

## Labels and addresses

Global labels use `name:` and must not start with a dot. Local labels use `.name:` and are visible only within the scope of the most recently defined global label. A local label must follow a global label, and the same local name can be reused under a different global label.

```asm
main:
    ld r0, #10
.1:
    djnz r0, .1
    ret

sub1:
    ld r1, #10
.1:
    djnz r1, .1
    ret
```

Labels can be referenced before or after their definitions. Global labels are included in the `.labels` output; local labels are not.

For label-valued immediate operands, `hi(label)` selects the high byte and `lo(label)` selects the low byte:

```asm
ld r0, #hi(buffer)
ld r1, #lo(buffer)
```

Without one of these selectors, the register-based immediate forms use the high byte for an even register number and the low byte for an odd register number.

### Jumps

`jr` and conditional `jr` instructions automatically use the two-byte relative form when the target displacement is between -128 and 127. If the displacement is outside that range, the assembler emits the corresponding three-byte `jp` instruction instead. `djnz` has no such fallback and reports an error if its target is out of range.

Conditional jumps accept these condition names (case-insensitive):

`F`, `LT`, `LE`, `ULE`, `OV`, `MI`, `EQ`/`Z`, `ULT`/`C`, `GE`, `GT`, `UGT`, `NOV`, `PL`, `NE`/`NZ`, and `UGE`/`NC`.

A label-based `jp` that could instead use `jr` produces a warning, but remains a `jp`.

## Supported mnemonics

| Group                       | Mnemonics                                                                                                |
| --------------------------- | -------------------------------------------------------------------------------------------------------- |
| Unary/register operations   | `dec`, `rlc`, `inc`, `da`, `pop`, `com`, `push`, `decw`, `rl`, `incw`, `clr`, `rrc`, `sra`, `rr`, `swap` |
| Binary arithmetic and logic | `add`, `adc`, `sub`, `sbc`, `or`, `and`, `tcm`, `tm`, `cp`, `xor`                                        |
| Loads                       | `ld`, `lde`, `ldc`, `ldei`, `ldci`                                                                       |
| Control flow                | `call`, `jp`, `jr`, `djnz`                                                                               |
| Flags and system operations | `srp`, `di`, `ei`, `ret`, `iret`, `rcf`, `scf`, `ccf`, `nop`                                             |

Common operand forms include immediate, register, indirect, and indexed loads:

```asm
ld r0, #40          ; immediate
ld r1, r2           ; register
ld r2, @r6          ; indirect
ld r2, %9E(r6)      ; indexed
lde r6, @rr0        ; register-pair operand
jr Z, loop
djnz r4, loop
call routine
```

## Examples

See [examples](examples/) for complete assembly sources and their expected binary/listing artifacts, including ROM and video ROM sources for the JU+TE computer.

## PS

Initially, this project was written in Java, then - with AI help - converted to Go.
The Java part you can find in the `java` branch of this repository.
