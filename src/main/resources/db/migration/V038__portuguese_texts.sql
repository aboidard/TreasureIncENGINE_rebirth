-- The Portuguese (Brazil) texts of what the administration writes (Maestro): characters, events, portals, gifts,
-- maintenance and news. Same types and limits as the English ones, all optional: without one, the client shows its own
-- translation of a character (found by its number), and for the rest the English text, or else the French one.
-- To play before the engine that reads them is deployed; the engine before does not know these columns and keeps
-- working. create_db.sql of treasure-inc-conf already includes them.
-- Afterwards, delete the Redis keys of the characters, of the events and of the portals, or open their tabs in the
-- administration, which read the tables again.

ALTER TABLE public.game_characters ADD COLUMN IF NOT EXISTS name_pt character varying(100);

ALTER TABLE public.game_events
    ADD COLUMN IF NOT EXISTS name_pt character varying(100),
    ADD COLUMN IF NOT EXISTS description_pt character varying(500);

ALTER TABLE public.game_portals ADD COLUMN IF NOT EXISTS name_pt character varying(100);

ALTER TABLE public.gifts ADD COLUMN IF NOT EXISTS title_pt character varying(120);

ALTER TABLE public.app_settings ADD COLUMN IF NOT EXISTS maintenancereason_pt character varying(500);

ALTER TABLE public.news_articles
    ADD COLUMN IF NOT EXISTS title_pt character varying(100),
    ADD COLUMN IF NOT EXISTS summary_pt character varying(300),
    ADD COLUMN IF NOT EXISTS body_pt text CHECK (char_length(body_pt) <= 20000);

-- The names of the characters, those of the Unity client (Assets/Localization/strings.csv, keys character.<num>.name).
-- It changes nothing on a new database: the engine fills the table when it starts, with these names.
UPDATE public.game_characters g
SET name_pt = v.name_pt
FROM (VALUES
    (1, 'Kentucky Johanes'),
    (2, 'Brok, o intendente'),
    (3, 'Vax, o cabo'),
    (4, 'Gnik, o goblin'),
    (5, 'Maëlle, a escudeira'),
    (6, 'Durgan, o anão carregador'),
    (7, 'Samir, o explorador das areias'),
    (8, 'Grokk, o orc'),
    (9, 'Patas-de-Veludo, a felina'),
    (10, 'Brann Barba-de-Cobre'),
    (11, 'Dama Aurore, a cavaleira'),
    (12, 'Engrenagem, o cavaleiro mecânico'),
    (13, 'Tariq, o guardião turquesa'),
    (14, 'Brunhilde, a Nórdica'),
    (15, 'Sylvaëlle, a elfa escarlate'),
    (16, 'Elwyn, o elfo de prata'),
    (17, 'Rakham, o velho paladino'),
    (18, 'Aurélio, o guerreiro de ouro'),
    (19, 'Barão Meia-Noite, o cavaleiro púrpura'),
    (20, 'Malphas, o Chifrudo')
) AS v(num, name_pt)
WHERE g.num = v.num AND (g.name_pt IS NULL OR g.name_pt = '');

-- The labels of the events and of the portals, by code: a code that does not exist on this database is skipped.
UPDATE public.game_events e
SET name_pt = COALESCE(NULLIF(e.name_pt, ''), v.name_pt),
    description_pt = COALESCE(NULLIF(e.description_pt, ''), v.description_pt)
FROM (VALUES
    ('lancement', 'Evento de lançamento',
     'Para comemorar o lançamento do Treasure Inc: uma expedição por dia, 1000 gemas em jogo!'),
    ('raid-gardakan', 'Raid em Gardakan',
     'No fundo das minas de Gardakan, Fulbubulg, o Terrível, um troll das cavernas, guarda seu tesouro. Envie três aventureiros experientes (nível 20 recomendado) para tomá-lo de volta!'),
    ('raid-poule-phoque', 'Raid da Galinha-foca',
     'Metade galinha, metade foca, inteiramente de mau humor: a Galinha-foca bloqueia a galeria. Envie três aventureiros equipados (nível 5 recomendado) para desalojá-la!')
) AS v(code, name_pt, description_pt)
WHERE e.code = v.code;

UPDATE public.game_portals p
SET name_pt = v.name_pt
FROM (VALUES
    ('masterpack1', 'Masterpack vol. 1'),
    ('masterpack2', 'Masterpack vol. 2'),
    ('portail_lancement', 'Portal de lançamento')
) AS v(code, name_pt)
WHERE p.code = v.code AND (p.name_pt IS NULL OR p.name_pt = '');

-- The first articles of the news, by code. replace(): the line ends of this file must not reach the texts.
UPDATE public.news_articles
SET title_pt = COALESCE(NULLIF(title_pt, ''), 'De olho na forja'),
    summary_pt = COALESCE(NULLIF(summary_pt, ''), 'Minério, plantas, um pouco de paciência: como transformar uma bugiganga em equipamento de verdade.'),
    body_pt = COALESCE(NULLIF(body_pt, ''), replace($body$A forja transforma um item comum do seu inventário em **equipamento**. Ela precisa de ouro, **lingotes** e **tecido**.

## De onde vêm os materiais

Da **mina**. Alinhe os blocos de minério e de plantas para recolher alguns e depois traga tudo de barco. Quanto mais nobre o metal, mais raro ele é.

## Os lingotes

![10 minérios rendem 1 lingote](upload:59fec2b7d65409eadc9aef6b6c08f7ce)

Na aba Lingotes, **10 minérios do mesmo metal** rendem um lingote. Existem sete metais, do cobre ao adamantium.

![Os sete lingotes, do mais comum ao mais raro](upload:9975a9fea9ecab1cdf8b1beeeb3f399e)

## O tecido

![10 plantas rendem 1 tecido](upload:c1408022c022b14478f4ce1a8aa9e501)

Na aba Tecidos, **10 plantas do mesmo tipo** rendem um tecido. Duas plantas diferentes dão o mesmo tecido, mas não se misturam.

## As receitas

A raridade do item decide o metal e a quantidade:

- **Comum:** 2 de cobre
- **Incomum:** 4 de bronze
- **Raro:** 6 de oricalco
- **Épico:** 8 de cobalto
- **Lendário:** 10 de adamantium

A forma do item decide o material:

- Espada, escudo, capacete: lingotes.
- Botas, luvas: tecido, na mesma quantidade.
- Armadura: lingotes e, além deles, metade dessa quantidade em tecido.
- Anel, amuleto: metade dos lingotes.
- Talismã: metade do tecido.
- A partir de épico, **todas as peças** pedem os dois materiais.

## Antes de forjar

- Só itens com forma de equipamento podem ser forjados.
- Os atributos são sorteados: quanto mais raro o item, mais altos eles são.
- Guarde suas bugigangas épicas e lendárias: depois de forjadas, elas são suas melhores peças.$body$, E'\r', ''))
WHERE code = 'focus-forge';

UPDATE public.news_articles
SET title_pt = COALESCE(NULLIF(title_pt, ''), 'O que há de novo na Treasure Inc.? Notas da versão 1.9.0'),
    summary_pt = COALESCE(NULLIF(summary_pt, ''), 'Cinco expedições de uma vez, uma nova raid e XP até na derrota. Marius chama isso de progresso.'),
    body_pt = COALESCE(NULLIF(body_pt, ''), replace($body$Marius tirou o pó da casa. Veja o que muda para os seus caçadores de tesouros.

## Cinco expedições de uma vez

No mapa, toque em **até 5 áreas**: elas são numeradas na ordem. Depois escolha o mesmo número de heróis, e todo mundo parte junto.

![Cinco áreas escolhidas no mapa de Mordak](upload:d5344fc03c0fba3ab93b2300ceb62c38)

- O batedor vasculha todas as áreas escolhidas com um só toque.
- Na volta, o botão **Reenviar** manda o mesmo herói de novo para a mesma área.

## Nova raid: a Galinha-foca

Metade galinha, metade foca, e fácil de irritar. Uma raid pensada para as equipes iniciantes, com **XP em dobro** em jogo.

## Perder rende um pouco

Uma raid perdida agora dá XP: quanto mais o chefe sofreu, mais você ganha. No máximo, metade do que rende uma vitória.

## Lugares para terminar de vez

Uma região se abre quando as **24 áreas** da anterior estão terminadas. Uma área terminada ganha uma **marca verde**, e a barra acima do mapa faz a contagem.

## E para os novos recrutas

O treinamento do Marius agora termina com uma descida à mina. Ele prometeu que não tinha perigo. Ele promete muita coisa.$body$, E'\r', ''))
WHERE code = 'quoi-de-neuf';

UPDATE public.news_articles
SET title_pt = COALESCE(NULLIF(title_pt, ''), 'Raids em andamento: a Galinha-foca e Fulbubulg'),
    summary_pt = COALESCE(NULLIF(summary_pt, ''), 'Dois chefes, dois climas. Os golpes deles, as recompensas e as equipes que voltam inteiras.'),
    body_pt = COALESCE(NULLIF(body_pt, ''), replace($body$Uma raid envia **três heróis diferentes** contra um único chefe. As raids ficam nos eventos, e você pode tentar quantas vezes quiser.

## O que os dois chefes fazem

- Eles acertam um herói **ao acaso**: ninguém está a salvo lá atrás.
- A cada 4 ataques, um **golpe esmagador** atinge a equipe toda.
- Com menos de 30% da vida, eles entram em **fúria**: mais rápidos e mais fortes.
- Depois de 3 minutos, a equipe volta de mãos vazias.

## A Galinha-foca

![A Galinha-foca prepara um golpe pesado](upload:5309a0ebeb04e8ef35fa74aef218fc80)

A raid das equipes iniciantes. Ela não prende ninguém, e a fúria dela é moderada.

**Para ganhar:** um item incomum ou melhor, e XP em dobro.

![Kentucky, Grokk e Patas-de-Veludo](upload:0e6a40518b974130558836c789b6485c)

**Equipe recomendada:** Kentucky, Grokk e Patas-de-Veludo, nível 8, com todos os espaços preenchidos por itens **incomuns**. Antes disso dá para tentar, mas vai ser apertado.

- Com Kentucky, Brok e Vax, ganhe mais alguns níveis antes de ir.
- Uma cavaleira de rank B, como Dama Aurore, é uma ajuda preciosa.
- Com equipamento comum, prepare-se para sofrer.

## Fulbubulg, o Terrível

![Fulbubulg ergue sua clava](upload:de20d2bbd31992c5f20a2046c363be36)

Uma montanha de músculos com oito vezes mais vida. Além disso, ele **prende** um herói de vez em quando, que fica 5 segundos sem poder atacar.

**Para ganhar:** 20.000 moedas, 5 itens e um item de bela raridade garantido (ela está indicada na ficha da raid).

![Sylvaëlle, Rakham e Brunhilde](upload:d325ec61cc2cdbf688cacf1445347400)

**Equipe recomendada:** Sylvaëlle, Rakham e Brunhilde, nível 20, com equipamento **épico** completo. Uma equipe sólida para fazer frente a ele.

- Sem rank A, Dama Aurore, Tariq e Brunhilde também têm chance com itens épicos, com muito mais treino.
- Com equipamento raro, até uma equipe de rank A vai ter trabalho.

## Os conselhos do Marius

- Preencha **os 9 espaços** de cada herói: o equipamento conta mais do que o nível.
- A constituição dá vida e defesa: é ela que mantém você de pé diante do golpe esmagador.
- Uma raid ocupa dois lugares de expedição e prende os três heróis até a abertura do baú.
- Perdeu? Mesmo assim, você ganha um pouco de XP. Equipe-se melhor e volte lá.$body$, E'\r', ''))
WHERE code = 'raids-en-cours';
