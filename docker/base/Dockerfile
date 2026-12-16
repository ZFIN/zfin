# JDK 25 for the build's Java toolchain (ZFIN-10361), copied in from the Temurin image below.
FROM eclipse-temurin:25-jdk-noble AS jdk25

# Pin the Ubuntu release (noble) so we can hardcode "noble" in the apt repo
# lists below and drop the lsb-release package. If you bump this tag, update the
# "noble" strings in this file and in docker/compile/Dockerfile to match.
#
# Gradle itself stays on this image's JDK 21: Gradle 8 cannot run on JDK 25. build.gradle
# asks for a Java 25 toolchain, which Gradle finds on its own under /usr/lib/jvm, and
# compiles, tests and runs every JavaExec task (loads, GWT) with it.
FROM gradle:8-jdk21-noble

ENV DEBIAN_FRONTEND=noninteractive

COPY --from=jdk25 /opt/java/openjdk /usr/lib/jvm/temurin-25
# Share JDK 21's trust store, so certificates added to it (e.g. the RHEL IPA CA in the
# jenkins image, the CA fixes below) apply to code running on JDK 25 too.
RUN ln -sf /opt/java/openjdk/lib/security/cacerts /usr/lib/jvm/temurin-25/lib/security/cacerts

# --- APT packages (single layer, cache cleaned in the same layer) ---
# Add the PostgreSQL and NodeSource repos, install everything in one shot, then
# purge packages we inherit from the base gradle image but never use.
#
# pigz: parallel gzip, for tooling that tars volumes. tar's own gzip is single-threaded and
# CPU-bound; pigz is a drop-in replacement that scales across cores and writes an ordinary
# gzip stream.
#
# Both repo signing keys are dropped into /etc/apt/trusted.gpg.d as
# ASCII-armored files (.asc), which apt reads directly — so we don't need a
# `gpg --dearmor` step (and therefore don't depend on gnupg being preinstalled).
ADD pgdg.asc /etc/apt/trusted.gpg.d/pgdg.asc
RUN curl -fsSL https://deb.nodesource.com/gpgkey/nodesource-repo.gpg.key \
        -o /etc/apt/trusted.gpg.d/nodesource.asc \
    && echo "deb http://apt.postgresql.org/pub/repos/apt noble-pgdg main" \
        > /etc/apt/sources.list.d/pgdg.list \
    && echo "deb https://deb.nodesource.com/node_24.x nodistro main" \
        > /etc/apt/sources.list.d/nodesource.list \
    && apt update && apt install -y --no-install-recommends \
       ant tcsh sudo \
       vim nano iputils-ping \
       libwww-perl libdbi-perl libdbd-pg-perl libmime-lite-perl libjson-perl \
       rsync bind9-dnsutils \
       gnupg msmtp jq file \
       pigz \
       postgresql-client-18 \
       nodejs \
    && npm install -g npm \
    # Remove unused packages inherited from the base gradle image
    && apt purge -y python3-breezy mercurial subversion binutils git-lfs \
    && apt autoremove -y \
    && apt clean && rm -rf /var/lib/apt/lists/*

# --- Mail config ---
COPY ./msmtprc /etc/
RUN ln -s /usr/bin/msmtp /usr/lib/sendmail

# --- Groovy (extracted at build time) ---
RUN mkdir /opt/misc
COPY ./apache-groovy-binary-4.0.29.zip.sha256 /opt/misc/
RUN cd /opt/misc \
    && wget -q https://groovy.jfrog.io/artifactory/dist-release-local/groovy-zips/apache-groovy-binary-4.0.29.zip \
    && sha256sum -c apache-groovy-binary-4.0.29.zip.sha256 \
    && unzip -q apache-groovy-binary-4.0.29.zip \
    && ln -s groovy-4.0.29 groovy \
    && rm apache-groovy-binary-4.0.29.zip

# Java 11+ removed JAXB from the standard library, so add it back in for Groovy
RUN cd /opt/misc/groovy/lib \
    && wget -q https://repo1.maven.org/maven2/javax/xml/bind/jaxb-api/2.2.3/jaxb-api-2.2.3.jar \
    && wget -q https://repo1.maven.org/maven2/com/sun/xml/bind/jaxb-impl/4.0.5/jaxb-impl-4.0.5.jar \
    && chown -R gradle:gradle /opt/misc

# --- Bowtie / Bowtie2 ---
# These tools (~555MB extracted) are no longer baked into the image. Like
# ab-blast, they are mounted in from the host at runtime by docker-compose at
# /opt/misc/bowtie and /opt/misc/bowtie2 (see ${DOCKER_BOWTIE_PATH}). The few
# Jenkins jobs that need them reference /opt/misc/bowtie/bowtie etc. directly.

# --- Directory structure + symlinks + groups (single layer) ---
RUN mkdir -p /opt/zfin/www_homes/zfin.org/server_apps/jenkins/jenkins-home \
             /opt/zfin/tls/certs /opt/zfin/tls/private \
             /opt/zfin/catalina_bases/zfin.org \
             /opt/zfin/download-files /opt/zfin/bin \
             /opt/zfin/static \
             /usr/local/tomcat/lib /local/bin \
             /research /mnt/research \
    && ln -s /usr/bin/perl /opt/zfin/bin/perl \
    && chown -R gradle:gradle /opt/zfin/ \
    && ln -s /usr/bin/wget /local/bin/wget \
    && ln -s /usr/bin/gunzip /local/bin/gunzip \
    && ln -s /mnt/research/vol/archive /research/zarchive \
    && ln -s /mnt/research/vol/blast /research/zblast \
    && ln -s /mnt/research/vol/blast /research/zblastfiles \
    && ln -s /mnt/research/vol/central /research/zcentral \
    && ln -s /mnt/research/vol/prod /research/zprod \
    && ln -s /mnt/research/vol/prod /research/zprodmore \
    && ln -s /mnt/research/vol/unloads /research/zunloads \
    && ln -s /mnt/research/vol/users /research/zusers \
    # Groups and user membership
    && groupmod -n zfin gradle \
    && groupadd -g 1076 fishadmin && usermod -aG fishadmin gradle \
    && groupadd -g 1476 zfishweb  && usermod -aG zfishweb gradle \
    && groupadd -g 1477 zfloadup  && usermod -aG zfloadup gradle \
    && groupadd -g 8983 solr \
    && adduser gradle root \
    && adduser gradle solr

#eMudhra CA certificate compromise fix
RUN sed -i \
  -e 's|^mozilla/emSign_ECC_Root_CA_-_G3.crt|!&|' \
  -e 's|^mozilla/Comodo_AAA_Services_root.crt|!&|' \
  /etc/ca-certificates.conf \
  && update-ca-certificates \
  && touch /var/lib/ca-certificates-java/fresh \
  && dpkg-reconfigure ca-certificates-java

USER gradle
# Pre-create the cache mountpoints so a fresh named volume mounted here inherits
# gradle ownership (Docker seeds an empty volume from the image dir's metadata).
# .gradle already ships gradle-owned from the upstream image; .npm and .m2 don't
# exist upstream, so without this Docker creates the volume root as root:root and
# the unprivileged gradle user can't write to it (npm ci fails with EACCES).
RUN mkdir -p /home/gradle/.npm /home/gradle/.m2
COPY ./bash_profile /tmp/bash_profile
RUN cat /tmp/bash_profile >> /home/gradle/.profile \
    && git config --global --add safe.directory /opt/zfin/source_roots/zfin.org \
    && echo 'cd /opt/zfin/source_roots/zfin.org' >> /home/gradle/.bashrc

CMD ["/bin/bash","-l"]

# --- Optional: JetBrains Perl debugger (Devel::Camelcadedb) ---
# Uncomment the lines below to install the Camelcadedb module for remote Perl
# debugging with IntelliJ/WebStorm. This requires build-essential to compile XS
# extensions and adds ~1-2 min to the build. Do not commit uncommented.
#
# USER root
# RUN apt update && apt install -y --no-install-recommends build-essential cpanminus \
#     && cpanm --notest Devel::Camelcadedb \
#     && apt purge -y build-essential cpp gcc g++ make dpkg-dev cpanminus \
#     && apt autoremove -y \
#     && apt clean && rm -rf /var/lib/apt/lists/* /tmp/* /root/.cpanm
# USER gradle

# jenkins-cli, for every image built on this one: jenkins (which has the WAR to unzip) and
# compile (which downloads the jar from the running Jenkins instead). It resolves credentials
# from the jenkins-home secrets on www_data, a volume both mount, and talks to
# http://jenkins:9499/jobs over the compose network, so the common case needs no arguments.
# `jenkins-cli --help` for usage.
ADD --chown=gradle:zfin ./jenkins-cli /usr/local/bin/jenkins-cli
RUN chmod 755 /usr/local/bin/jenkins-cli
