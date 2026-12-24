# MotorPulse testing updates

Merge to master to start the first signed build. Configure the four existing ANDROID_SIGNING secrets with the same keystore used for installed testing builds. The build requires tests, signature verification and a matching package and version. The publish job needs permission to write GitHub Releases. Every successful current master push publishes MotorPulse-testing.apk publicly as the latest release. Do not put private information in commit messages. Branch builds and manual runs do not publish.

Install the first signed release manually over com.sriram.bikemileagepro.testing. Never uninstall to solve a signing error without backing up your data. Preview and original packages do not receive these updates. Keep the build-apk workflow identity stable because version codes use 10000 plus its run number.

Launch checks use GitHub's public latest release API, with a one-hour cooldown after success. Settings → About → Check for updates bypasses it. Ride detection must be off to show the dialog. Select Update now, then Install. If prompted, allow this source and return to Install. Android confirms installation. Cached downloads expire on a later check after a day.

Device acceptance checks
- Test launch with both saved themes and system night modes. Verify the launcher, splash, and installed name.
- Keep a ride and a fuel record. Install the next higher signed build and verify both remain.
- Check offline startup, Update later, cancellation, denied install permission, and a subsequent retry.
- Reject wrong signing key, package, checksum, and equal or older versions.
