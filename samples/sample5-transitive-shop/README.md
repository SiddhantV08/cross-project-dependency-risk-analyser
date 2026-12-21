# Sample 5: transitive shop (needs `--repo samples/mock-repo`)

Two projects whose risky libraries arrive **transitively**: none of them is in their own poms.

| Project | What happens |
|---|---|
| storefront | `acme-http-client 1.4.0` → `log4j-core 2.14.1` (Log4Shell, depth 2) and `jackson-databind 2.12.3` (version from the *library's* parent pom); `acme-commons 1.1` → `commons-text 1.9` (Text4Shell, depth 3); `snakeyaml` version from an imported BOM (1.33, CVE-2022-1471); `commons-collections 3.2.1` from legacy-utils is **excluded**; h2 (optional) and junit (test) of the client are not inherited |
| checkout | uses storefront, declares `log4j-core 2.17.2` directly (**nearest wins**: the client's 2.14.1 loses) and pins `jackson-databind 2.15.2` in dependencyManagement (overrides the transitive version), but still gets Text4Shell through the client |

```sh
java -cp build/classes com.cpdra.Main --cli samples/sample5-transitive-shop --repo samples/mock-repo --no-m2
```
