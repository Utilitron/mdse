# Releasing MDSE

## Once: set up Maven Central

The Maven Central account, its token and the signing key are the same as for LlamaFFM. Its [RELEASING.md](https://github.com/Utilitron/LlamaFFM/blob/main/RELEASING.md) describes how to make them.

1. Create an environment called `maven-central` under [*Settings > Environments*](https://github.com/Utilitron/mdse/settings/environments), and add these secrets to it: `CENTRAL_USERNAME`, `CENTRAL_PASSWORD`, `MAVEN_GPG_KEY` and `MAVEN_GPG_PASSPHRASE`. They have the same values as in LlamaFFM.
2. Run the workflow [Check release setup](.github/workflows/check-release-setup.yml). It checks the key and the token without uploading anything. Run it again after you replace one.

## Every release

1. Set the release version, without `-SNAPSHOT`, in every `pom.xml` and in the README. Merge it, and tag the commit, such as `v1.0.0`.
2. Run the workflow [Upload release to Maven Central](.github/workflows/release.yml) on the tag. It tests, signs and uploads the modules, and drafts the GitHub release. `mdse-ui` is an application, so it goes to the GitHub release only.
3. Look at the upload under *Publish > Deployments* on [central.sonatype.com](https://central.sonatype.com), and press **Publish**. A published version can never be changed or deleted.
4. Publish the draft under [Releases](https://github.com/Utilitron/mdse/releases).
5. Set the next version, such as `1.1.0-SNAPSHOT`, in every `pom.xml`.

To see what a release contains without uploading anything, set `MAVEN_GPG_KEY` and `MAVEN_GPG_PASSPHRASE` and run `mvn clean verify -Prelease,central`.
