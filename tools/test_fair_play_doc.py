import unittest

from tools import gen_fair_play_doc as guide


class FairPlayGuideTest(unittest.TestCase):
    def test_checked_in_guide_matches_every_generated_section(self):
        expected = guide.render(guide.CATALOG.read_text(encoding='utf-8'))
        self.assertEqual(guide.DOC.read_bytes(), expected.encode('utf-8'),
                         'Regenerate the guide with python tools/gen_fair_play_doc.py')

    def test_player_dots_do_not_imply_the_whole_minimap_is_off(self):
        source = guide.CATALOG.read_text(encoding='utf-8')
        off = guide.render(source).split('## Off in a fresh install')[1].split('## On in a fresh install')[0]
        self.assertIn('| Minimap | Show Players |', off)
        self.assertNotIn('- Minimap\n', off)
        with self.assertRaisesRegex(ValueError, 'minimapNewOption'):
            guide.render(source.replace('"minimapShowPlayers"', '"minimapNewOption"'))

    def test_unparsed_classification_cannot_silently_drop_a_feature(self):
        source = guide.CATALOG.read_text(encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'one classification'):
            guide.render(source.replace('classify("zoom",', 'anotherMethod("zoom",'))
