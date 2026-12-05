import { artist, track } from './match';
import { compare } from './twin';
import type { Profile, TwinResult } from './types';

/**
 * Example data for Demo mode. Both people are invented; only the artists and songs are real.
 * Lets anyone see the whole flow without an account or listening history.
 */
const demoMe: Profile = {
  name: 'voce_exemplo',
  accounts: [{ source: 'demo', user: 'voce_exemplo', url: 'https://listenbrainz.org/' }],
  artists: [
    artist('Caetano Veloso', 812), artist('Gilberto Gil', 640), artist('Gal Costa', 512),
    artist('Tim Maia', 470), artist('Os Mutantes', 401), artist('Radiohead', 388),
    artist('Novos Baianos', 310), artist('Jorge Ben Jor', 287), artist('Björk', 250),
    artist('Clube da Esquina', 198), artist('Arthur Verocai', 120), artist('Khruangbin', 96),
    artist('Boards of Canada', 64), artist('Hermeto Pascoal', 41), artist('Cartola', 33),
  ],
  tracks: [
    track('Sozinho', 'Caetano Veloso', 60), track('Expresso 2222', 'Gilberto Gil', 44),
    track('Baby', 'Gal Costa', 41), track('Ela Partiu', 'Tim Maia', 30),
    track('Panis et Circenses', 'Os Mutantes', 29), track('Reckoner', 'Radiohead', 28),
    track('Preta Pretinha', 'Novos Baianos', 22), track('Taj Mahal', 'Jorge Ben Jor', 21),
    track('Hyperballad', 'Björk', 19), track('Na Rua, Na Chuva, Na Fazenda', 'Hyldon', 9),
  ],
};

const demoTwin: Profile = {
  name: 'gemeo_exemplo',
  accounts: [{ source: 'demo', user: 'gemeo_exemplo', url: 'https://listenbrainz.org/' }],
  artists: [
    artist('Gilberto Gil', 930), artist('Caetano Veloso', 701), artist('Jorge Ben Jor', 520),
    artist('Gal Costa', 402), artist('Marcos Valle', 380), artist('Os Mutantes', 333),
    artist('Tim Maia', 290), artist('Azymuth', 240), artist('Björk', 160),
    artist('Hermeto Pascoal', 140), artist('Arthur Verocai', 133), artist('Stereolab', 90),
    artist('Novos Baianos', 70), artist('Elza Soares', 55), artist('Tame Impala', 40),
  ],
  tracks: [
    track('Refazenda', 'Gilberto Gil', 71), track('Samba e Amor', 'Caetano Veloso', 52),
    track('Mas Que Nada', 'Jorge Ben Jor', 47), track('Estrelar', 'Marcos Valle', 44),
    track('Sozinho', 'Caetano Veloso', 40), track('Linha do Horizonte', 'Azymuth', 31),
    track('Na Baixa do Sapateiro', 'Gal Costa', 25), track('Bebê', 'Hermeto Pascoal', 20),
    track('Caboclo', 'Arthur Verocai', 18),
  ],
};

export function demoResult(): TwinResult {
  return compare(demoMe, demoTwin, 'demo', {
    listenbrainzSimilarity: 0.71,
    candidates: [
      { user: 'gemeo_exemplo', source: 'demo', url: 'https://listenbrainz.org/', similarity: 0.71 },
      { user: 'prima_exemplo', source: 'demo', url: 'https://listenbrainz.org/', similarity: 0.54 },
      { user: 'vizinho_exemplo', source: 'demo', url: 'https://listenbrainz.org/', similarity: 0.38 },
    ],
  });
}
