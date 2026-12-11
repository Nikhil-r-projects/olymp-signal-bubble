# Release builds are shrunk and obfuscated by R8. Components named in AndroidManifest.xml are kept
# automatically. Everything else is renamed and moved into one short package.
-repackageclasses ''
-allowaccessmodification
# Strip any android.util.Log calls if they are ever added.
-assumenosideeffects class android.util.Log { *; }
