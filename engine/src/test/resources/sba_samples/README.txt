Place local SBA1 v2 part files (e.g., app, splits, libs, dat, extdat, exp, med)
in this directory to run SbaSampleConformanceTest against them.

If the sample is encrypted, pass its passphrase via:
  -Dsba.sample.passphrase=<password>
or environment variable:
  SBA_SAMPLE_PASSPHRASE=<password>

When no sample file is present (ignoring dotfiles and this README.txt),
sampleFilesConformance() and passwordSampleStructuralConformance() skip cleanly.
