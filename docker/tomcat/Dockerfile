# Noble, like the base and compile images: the plain tomcat:10-jdk25 tag is on a newer Ubuntu.
FROM tomcat:10.1-jdk25-temurin-noble

# ImageMagick is no longer needed: thumbnail/medium image generation is now done
# in pure Java by org.zfin.figure.service.ImageService (no `convert` binary).

#Delete the user with id 1000 (ubuntu) if they exist -- will also delete group with id of 1000
RUN id -u 1000 && userdel $(id -un 1000)

#TODO: figure out how to use tomcat instead of zfishweb (needs postgresql permission)
RUN addgroup --gid 1000 zfin && \
    adduser --home /usr/local/tomcat --no-create-home --ingroup zfin --disabled-password --gecos '' zfishweb

# /research/zprod(more) symlink shim, pared down to the gff3 path tomcat reads
RUN mkdir -p /research /mnt/research/vol/prod \
    && ln -s /mnt/research/vol/prod /research/zprod \
    && ln -s /mnt/research/vol/prod /research/zprodmore
RUN mkdir -p /opt/zfin/loadUp

# Shared volumes with compile: declare them so fresh volumes seed gradle-owned, not root.
RUN mkdir -p /opt/zfin/catalina_bases/zfin.org /opt/apache/apache-tomcat/conf /opt/zfin/www_homes/zfin.org \
    && chown 1000:1000 /opt/zfin/catalina_bases/zfin.org /opt/apache/apache-tomcat/conf /opt/zfin/www_homes/zfin.org

RUN groupadd -g 1476 zfishweb
RUN usermod  -aG zfishweb zfishweb
RUN groupadd -g 1477 zfloadup
RUN usermod  -aG zfloadup zfishweb

# --enable-native-access: tomcat-jni loads its native library with System::load, which
# JDK 25 warns about and a future JDK will block unless native access is granted.
RUN echo 'CATALINA_OPTS="${CATALINA_OPTS} \
--enable-native-access=ALL-UNNAMED \
-Duser.timezone=${TZ:-America/Los_Angeles} \
-Dcom.sun.management.jmxremote \
-Dcom.sun.management.jmxremote.local.only=false \
-Dcom.sun.management.jmxremote.authenticate=false \
-Dcom.sun.management.jmxremote.port=9012 \
-Djava.rmi.server.hostname=$(hostname -i) \
-Dcom.sun.management.jmxremote.rmi.port=9012 \
-Dcom.sun.management.jmxremote.ssl=false"' > bin/setenv.sh

# PostgreSQL JDBC driver. The version and checksum are build ARGs (build-scoped,
# not baked into the image like ENV would be) so they're named and easy to find/
# update together. When bumping PG_JDBC_VERSION, match it in the solr Dockerfile
# and the build.gradle file (for the web app) as well, and update the checksum.
#
# Fetched with a plain ADD and checked with sha256sum in the next step: the
# tomcat:*-jdk25 images ship without curl, and ADD --checksum needs BuildKit,
# which is currently disabled. ADD gives a remote file mode 600, so it is made
# readable for zfishweb here (run as root, before USER zfishweb, because
# /usr/local/tomcat/lib is root-owned). With BuildKit back on, both steps can
# become:
#   ADD --checksum=sha256:${PG_JDBC_SHA256} \
#       https://jdbc.postgresql.org/download/postgresql-${PG_JDBC_VERSION}.jar \
#       /usr/local/tomcat/lib/postgresql-${PG_JDBC_VERSION}.jar
ARG PG_JDBC_VERSION=42.7.8
ARG PG_JDBC_SHA256=2a32a9dcbc42d67a50ad3a0de5efd102c8d2be46720045f2cbd6689f160ab7c7
ADD https://jdbc.postgresql.org/download/postgresql-${PG_JDBC_VERSION}.jar \
    /usr/local/tomcat/lib/postgresql-${PG_JDBC_VERSION}.jar
RUN echo "${PG_JDBC_SHA256}  /usr/local/tomcat/lib/postgresql-${PG_JDBC_VERSION}.jar" \
        | sha256sum -c - \
    && chmod 644 /usr/local/tomcat/lib/postgresql-${PG_JDBC_VERSION}.jar

#eMudhra CA certificate compromise fix
RUN sed -i \
  -e 's|^mozilla/emSign_ECC_Root_CA_-_G3.crt|!&|' \
  -e 's|^mozilla/Comodo_AAA_Services_root.crt|!&|' \
  /etc/ca-certificates.conf \
  && update-ca-certificates

USER zfishweb
