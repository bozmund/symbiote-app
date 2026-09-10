# Mobile release workflow

For any Android app change, the user tests only a GitHub-published build.
Do not treat an APK built or copied locally as delivery, and do not ask the
user to manually download a local artifact. After validation, commit and push
the app changes to its configured upstream so the remote build/release flow
can publish the installable update. Report the remote commit/build status and
wait for the user to test that published version.
