# Solr test configset

`metadata.zip` contains all files under `solr_confs/metadata/conf/` from
[europeana/search](https://github.com/europeana/search).
The tests upload this archive through the ConfigSets API and switch the test collection
to it with MODIFYCOLLECTION. Only the alias plugin JAR goes into the Solr image filesystem.

Run [refresh-configset.sh](refresh-configset.sh) with Bash, `curl`, `unzip` and
`zip` installed. From this directory, run

```bash
./refresh-configset.sh
```

The script downloads the public GitHub archive and replaces `metadata.zip` in
the current directory after checking the required XML files. To upgrade, update `revision`
in the script and run it again.
