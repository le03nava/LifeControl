# The certificate fixture the sealer is tested against

`cadena-original-fixture.crt.der` is a **self-signed, test-only** X.509 certificate. It exists for exactly
two facts a sealer has to state and a test has to read back: its **serial in decimal** (the CFDI's
`NoCertificado`) and its **DER bytes in base 64** (the CFDI's `Certificado`).

## How it was made

Once, at authoring time, on 2026-11-15:

```bash
openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
  -set_serial 30001000000400002434 \
  -subj "/C=MX/O=LifeControl Test Fixture/CN=Cadena Original Fixture" \
  -keyout /dev/stdout -out fixture.crt > /dev/null
openssl x509 -in fixture.crt -outform DER -out cadena-original-fixture.crt.der
```

| Fact | Value |
| --- | --- |
| Bytes | `861` |
| SHA-256 of the DER | `80b848c5415f488da6ba17445255266a19afcef6d52b6f4e3b12879a35989d8f` |
| Serial (hex, as `openssl` prints it) | `01A058F68C5A560D82` |
| Serial (decimal, as the CFDI states it) | `30001000000400002434` |
| Subject | `C=MX, O=LifeControl Test Fixture, CN=Cadena Original Fixture` |
| Validity | 2026-11-15 → 2036-11-12 |

## Its private key is deliberately not here

The generation discarded the key (`-keyout /dev/stdout` into `/dev/null`), and this directory carries only
the certificate. Nothing needs the fixture's key: the suite that proves the signature **generates its own
RSA key pair** at run time, hands its PKCS#8 to the sealer as configuration, and verifies the seal with the
matching public key. A committed private key would be a credential in a repository, and asserting a
signature against a fixed byte string would prove only that the test can copy a constant.

## What it is not

It is not a CSD, it was not issued by the SAT, and it is not valid for stamping anything. It is a pair of
bytes whose serial and encoding a test can compare against, and nothing more.

---

# The certificate fixture whose serial is the number itself

`ascii-serial-fixture.crt.der` is the second shape a serial arrives in, and the one SAT's own CSDs use: the
DER `serialNumber` is the **twenty bytes of the certificate number**, not an integer. Reading those bytes as
an integer is a different number, and declaring that one is what a stamping authority rejects with
`303 El número de certificado no corresponde al Certificado de Sello Digital incluido en el CFDI`
(issue #1095, `odd/tasks/cfdi-fiscal-document.md`).

## How it was made

At authoring time, on 2026-12-10, mirroring the `-set_serial` call of SAT's own CSD for `EKU9003173C9`:

```bash
openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
  -set_serial 0x3330303031303030303030353030303033343136 \
  -subj "/C=MX/O=LifeControl Test Fixture/CN=ASCII Serial Fixture" \
  -keyout /dev/stdout -out ascii.crt > /dev/null
openssl x509 -in ascii.crt -outform DER -out ascii-serial-fixture.crt.der
```

`-set_serial` is given the **hex** of the digits on purpose: a decimal argument would build an integer
serial, which is the other fixture and the case that already passed.

| Fact | Value |
| --- | --- |
| Bytes | `866` |
| SHA-256 of the DER | `22faa63bdc4146ace29b49a65988870f066b8abccd457670d2af59bb7db1e360` |
| Serial (hex, as `openssl` prints it) | `3330303031303030303030353030303033343136` |
| Serial as text — the number SAT publishes, `NoCertificado` | `30001000000500003416` |
| Same bytes as an integer — what the sealer used to declare | `292233162870206001759766198462772978647764840758` |
| Subject | `C=MX, O=LifeControl Test Fixture, CN=ASCII Serial Fixture` |
| Validity | 2026-12-10 → 2036-12-07 |

Its private key is discarded exactly like its sibling's, and for the same reason.

## What it is not

It is not a CSD, it was not issued by the SAT, and it is not valid for stamping anything. It exists so that
the number a document declares can be asserted against the two readings of the same serial bytes.
