#!/usr/bin/env perl
#
# gb2fa.pl
#
# Usage:
#       gb2fa.pl  file.seq.gz
#
# Input:
#    compressed flat file from a GenBank release
# Output, in the current directory:
#    fasta files with the DNA and mRNA sequences of zebrafish, human and mouse,
#    and the other RNA sequences of zebrafish
#
# Fails if the file is damaged or holds fewer records than its header says.

use strict;
use warnings;

my %species = ('Danio rerio' => 'zf', 'Mus musculus' => 'ms', 'Homo sapiens' => 'hs');

my $gbfile = shift @ARGV or die "Usage: gb2fa.pl file.seq.gz\n";
my ($prefix) = $gbfile =~ m{([^/]+)\.seq\.gz$} or die "Error: file must have the extension '.seq.gz'.\n";

my %out;
foreach my $name (qw(zf_dna zf_mrna zf_oth_rna ms_dna ms_mrna hs_dna hs_mrna)) {
    open $out{$name}, '>', "${prefix}_$name.fa" or die "Cannot write ${prefix}_$name.fa: $!\n";
}

open my $in, '-|', 'gzip', '-dc', $gbfile or die "Cannot read $gbfile: $!\n";

my ($expected, $records) = (undef, 0);
while (my $line = <$in>) {
    if ($line =~ /^LOCUS /) {
        $records++;
        read_record($line);
    }
    elsif (!$records && $line =~ /^\s*(\d+) loci,/) {
        $expected = $1;
    }
}
close $in or die "$gbfile is damaged: gzip failed\n";
foreach my $name (keys %out) {
    close $out{$name} or die "Cannot write ${prefix}_$name.fa: $!\n";
}

die "$gbfile: no record count in the header\n" unless defined $expected;
die "$gbfile: $records records, the header says $expected\n" unless $records == $expected;

# Reads up to the end of the record. Most records are of other species, and some
# are whole chromosomes, so those are skipped without keeping them in memory.
sub read_record {
    my ($locus_line) = @_;
    my ($header, $abbrev) = ($locus_line, undef);

    while (1) {
        my $line = next_line();
        return if $line eq "//\n";
        last if $line =~ /^ORIGIN/;
        $header .= $line;
        if (!$abbrev && $line =~ /^  ORGANISM\s+(.+)\n/) {
            $abbrev = $species{$1};
            if (!$abbrev) {
                1 while next_line() ne "//\n";
                return;
            }
        }
    }

    my $seq = '';
    while ((my $line = next_line()) ne "//\n") {
        $line =~ tr/tcag//cd;
        $seq .= $line;
    }
    return unless $abbrev;

    my ($locus, $type) = $locus_line =~ /^LOCUS\s+(\S+)\s+\d+ bp\s+(\S+)/
        or die "$gbfile: cannot parse: $locus_line";
    my ($accession) = $header =~ /^VERSION\s+(\S+)/m or die "$gbfile: no VERSION in $locus\n";
    my ($definition) = $header =~ /^DEFINITION\s+(.+?)\.?\nACCESSION/ms or die "$gbfile: no DEFINITION in $locus\n";
    $definition =~ s/\n\s+/ /g;

    my $name = $type eq 'DNA' ? "${abbrev}_dna" : $type eq 'mRNA' ? "${abbrev}_mrna" : "${abbrev}_oth_rna";
    my $fh = $out{$name} or return;
    $seq =~ s/(.{60})/$1\n/g;
    print $fh ">gb|$accession|$locus $definition \n$seq\n\n" or die "Cannot write ${prefix}_$name.fa: $!\n";
}

sub next_line {
    my $line = <$in>;
    die "$gbfile ends within a record\n" unless defined $line;
    return $line;
}
