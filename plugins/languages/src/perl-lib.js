// Small pure Perl versions of two modules that need C code and are missing in this build of Perl.
export const MODULES = {
'/lib/POSIX.pm': String.raw`package POSIX;
# A part of POSIX for Curlypad: numbers, characters and time.
use strict; use warnings; no warnings 'redefine'; require Exporter; our @ISA = ('Exporter');
use constant { INT_MAX => 2147483647, INT_MIN => -2147483648, UINT_MAX => 4294967295, LONG_MAX => 9223372036854775807, LONG_MIN => -9223372036854775807 - 1,
  DBL_MAX => 1.7976931348623157e308, DBL_MIN => 2.2250738585072014e-308, DBL_EPSILON => 2.220446049250313e-16, FLT_MAX => 3.40282346638529e+38, FLT_EPSILON => 1.19209289550781e-07,
  EXIT_SUCCESS => 0, EXIT_FAILURE => 1, RAND_MAX => 2147483647, CHAR_BIT => 8, LC_ALL => 6, LC_NUMERIC => 1, LC_CTYPE => 0, LC_TIME => 2 };
sub floor { my $i = int $_[0]; $i > $_[0] ? $i - 1 : $i } sub ceil { my $i = int $_[0]; $i < $_[0] ? $i + 1 : $i }
sub trunc { int $_[0] } sub round { $_[0] < 0 ? ceil($_[0] - 0.5) : floor($_[0] + 0.5) } sub lround { round(@_) }
sub fmod { my ($x, $y) = @_; $x - $y * int($x / $y) } sub pow { $_[0] ** $_[1] } sub fabs { CORE::abs $_[0] } sub fmax { $_[0] > $_[1] ? $_[0] : $_[1] } sub fmin { $_[0] < $_[1] ? $_[0] : $_[1] }
sub tan { CORE::sin($_[0]) / CORE::cos($_[0]) } sub atan { CORE::atan2($_[0], 1) } sub asin { CORE::atan2($_[0], CORE::sqrt(1 - $_[0] ** 2)) } sub acos { CORE::atan2(CORE::sqrt(1 - $_[0] ** 2), $_[0]) }
sub sinh { (CORE::exp($_[0]) - CORE::exp(-$_[0])) / 2 } sub cosh { (CORE::exp($_[0]) + CORE::exp(-$_[0])) / 2 } sub tanh { sinh($_[0]) / cosh($_[0]) }
sub log10 { CORE::log($_[0]) / CORE::log(10) } sub log2 { CORE::log($_[0]) / CORE::log(2) } sub cbrt { $_[0] < 0 ? -((-$_[0]) ** (1 / 3)) : $_[0] ** (1 / 3) }
sub modf { my $i = int $_[0]; ($_[0] - $i, $i) } sub isatty { 0 } sub toupper { uc $_[0] } sub tolower { lc $_[0] } sub strstr { CORE::index($_[0], $_[1]) } sub setlocale { 'C' } sub _exit { CORE::exit($_[0]) } sub getpid { $$ }
sub strtol { my ($s, $b) = @_; $b ||= 10; my ($v, $n) = (0, 0); $s =~ s/^\s+//; my $m = $s =~ s/^-// ? -1 : 1; $s =~ s/^0x//i if $b == 16;
  for my $c (split //, lc $s) { my $d = $c =~ /[0-9]/ ? $c : $c =~ /[a-z]/ ? ord($c) - 87 : 99; last if $d >= $b; $v = $v * $b + $d; $n++ } wantarray ? ($m * $v, length($s) - $n) : $m * $v }
sub strtod { my ($s) = @_; $s =~ s/^\s*([-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?)//; my $v = defined $1 ? $1 + 0 : 0; wantarray ? ($v, length $s) : $v }
sub _days { my ($y, $m, $d) = @_; $y += floor($m / 12); $m %= 12; my $a = $m < 2 ? 1 : 0; my $z = $y + 1900 - $a; my $e = floor($z / 400); my $o = $z - $e * 400; $e * 146097 + $o * 365 + int($o / 4) - int($o / 100) + int((153 * ($m + 1 + ($a ? 12 : 0) - 3) + 2) / 5) + $d - 1 - 719468 }
sub mktime { my ($s, $i, $h, $d, $m, $y) = @_; ((_days($y, $m, $d) * 24 + $h) * 60 + $i) * 60 + $s }
sub strftime { my ($f, @t) = @_; my @n = CORE::gmtime(mktime(@t[0 .. 5])); my ($s, $i, $h, $d, $m, $y, $w, $j) = @n; my $epoch = mktime(@t[0 .. 5]);
  my @D = qw(Sunday Monday Tuesday Wednesday Thursday Friday Saturday); my @M = qw(January February March April May June July August September October November December); my $l = $h % 12 || 12;
  my %c = (Y => $y + 1900, C => sprintf('%02d', int(($y + 1900) / 100)), y => sprintf('%02d', $y % 100), m => sprintf('%02d', $m + 1), d => sprintf('%02d', $d), e => sprintf('%2d', $d), H => sprintf('%02d', $h), I => sprintf('%02d', $l),
    M => sprintf('%02d', $i), S => sprintf('%02d', $s), j => sprintf('%03d', $j + 1), p => $h < 12 ? 'AM' : 'PM', A => $D[$w], a => substr($D[$w], 0, 3), B => $M[$m], b => substr($M[$m], 0, 3), h => substr($M[$m], 0, 3),
    w => $w, u => $w || 7, n => "\n", t => "\t", '%' => '%', s => $epoch, Z => 'UTC', z => '+0000', U => sprintf('%02d', int(($j + 7 - $w) / 7)), W => sprintf('%02d', int(($j + 7 - ($w + 6) % 7) / 7)));
  my $th = $j - ($w + 6) % 7 + 3; my $yy = $y; if ($th < 0) { $yy--; $th += _days($yy + 1, 0, 1) - _days($yy, 0, 1) } else { my $n = _days($y + 1, 0, 1) - _days($y, 0, 1); if ($th >= $n) { $th -= $n; $yy++ } }
  $c{V} = sprintf('%02d', int($th / 7) + 1); $c{G} = $yy + 1900; $c{F} = "$c{Y}-$c{m}-$c{d}"; $c{T} = "$c{H}:$c{M}:$c{S}"; $c{X} = $c{T}; $c{R} = "$c{H}:$c{M}"; $c{D} = "$c{m}/$c{d}/$c{y}"; $c{x} = $c{D}; $c{r} = "$c{I}:$c{M}:$c{S} $c{p}"; $c{c} = "$c{a} $c{b} $c{e} $c{T} $c{Y}";
  $f =~ s/%([a-zA-Z%])/exists $c{$1} ? $c{$1} : "%$1"/ge; $f }
my @own = qw(INT_MAX INT_MIN UINT_MAX LONG_MAX LONG_MIN DBL_MAX DBL_MIN DBL_EPSILON FLT_MAX FLT_EPSILON EXIT_SUCCESS EXIT_FAILURE RAND_MAX CHAR_BIT LC_ALL LC_NUMERIC LC_CTYPE LC_TIME
  floor ceil fmod pow fabs tan atan asin acos sinh cosh tanh log10 modf isatty toupper tolower strstr setlocale strtol strtod mktime strftime);
our @EXPORT = @own; our @EXPORT_OK = qw(trunc round lround fmax fmin log2 cbrt _exit getpid printf sprintf);
our %EXPORT_TAGS = (limits_h => [qw(INT_MAX INT_MIN UINT_MAX LONG_MAX LONG_MIN CHAR_BIT)], float_h => [qw(DBL_MAX DBL_MIN DBL_EPSILON FLT_MAX FLT_EPSILON)], math_h => [qw(floor ceil fmod pow fabs tan atan asin acos sinh cosh tanh log10 modf)], locale_h => [qw(LC_ALL LC_NUMERIC LC_CTYPE LC_TIME setlocale)], stdlib_h => [qw(EXIT_SUCCESS EXIT_FAILURE RAND_MAX strtol strtod)], time_h => [qw(mktime strftime)]);
1;
`,
'/lib/Encode.pm': String.raw`package Encode;
# A part of Encode for Curlypad: UTF-8, Latin 1 and ASCII.
use strict; use warnings; require Exporter; our @ISA = ('Exporter');
our @EXPORT = qw(encode decode encode_utf8 decode_utf8 find_encoding); our @EXPORT_OK = qw(is_utf8 _utf8_on _utf8_off FB_CROAK FB_DEFAULT LEAVE_SRC); our %EXPORT_TAGS = (all => [@EXPORT, @EXPORT_OK]);
use constant { FB_DEFAULT => 0, FB_CROAK => 1, LEAVE_SRC => 8 };
sub _name { my $n = lc $_[0]; $n =~ s/[-_ ]//g; return 'utf8' if $n =~ /^utf8(strict)?$/; return 'latin1' if $n =~ /^(latin1|iso88591)$/; return 'ascii' if $n =~ /^(us)?ascii$/; die "Unknown encoding '$_[0]'\n" }
sub encode { my ($n, $s) = @_; return undef unless defined $s; my $e = _name($n); if ($e eq 'utf8') { utf8::encode($s); return $s } my $top = $e eq 'ascii' ? 127 : 255; join '', map { ord($_) > $top ? '?' : pack('C', ord $_) } split //, $s }
sub decode { my ($n, $s) = @_; return undef unless defined $s; my $e = _name($n); if ($e eq 'utf8') { utf8::decode($s) } $s }
sub encode_utf8 { encode('utf8', $_[0]) } sub decode_utf8 { decode('utf8', $_[0]) } sub is_utf8 { utf8::is_utf8($_[0]) } sub _utf8_on { utf8::decode($_[0]) } sub _utf8_off { utf8::encode($_[0]) }
sub find_encoding { my $n = eval { _name($_[0]) } or return undef; bless \$n, 'Encode::Curlypad' }
package Encode::Curlypad; sub name { my $n = $_[0]; $$n eq 'utf8' ? 'utf-8-strict' : $$n } sub encode { Encode::encode(${"$"}{$_[0]}, $_[1]) } sub decode { Encode::decode(${"$"}{$_[0]}, $_[1]) }
$INC{'Encode.pm'} ||= 1;
1;
`,
};
