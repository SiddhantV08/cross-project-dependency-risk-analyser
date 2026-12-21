# Mock Maven repository (offline tests)

A tiny repository in the standard Maven layout (`groupId/as/path/artifactId/version/artifactId-version.pom`),
so transitive resolution can be tested and demonstrated without network access:

```sh
java -cp build/classes com.cpdra.Main --cli samples/sample5-transitive-shop --repo samples/mock-repo --no-m2
```

- `org.acme.*` artifacts are **fictional** libraries made up for the scenario.
- The other poms are trimmed copies of real artifacts (coordinates and dependency lists only, no build sections).
- Only `.pom` files are here, because the analyser never needs jars.
