"""Tests use synthetic process metadata and never send real key events."""
import os
import unittest
from unittest.mock import patch
import terminals


class TestTerminals(unittest.TestCase):
    @patch.dict(os.environ, TERMUX_APP_PID='100')
    @patch('terminals.processes')
    def test_tab_order_and_child_detection(self, procs):
        procs.return_value={
            40:(100,40,34819,720,'tmux: client'),
            98:(100,98,34816,620,'bash'),
            1:(98,98,34816,630,'codex'),
            21:(12,21,34817,632,'python'),
        }
        rows=terminals.tabs()
        self.assertEqual([x['title'] for x in rows],['Codex CLI','tmux'])
        self.assertEqual(rows[0]['key'],'98-620')
        self.assertEqual(rows[1]['tty'],'/dev/pts/3')

    @patch('terminals.output')
    @patch('terminals.tabs',return_value=[])
    def test_closed_tab_never_dispatches(self, tabs, output):
        with self.assertRaises(ValueError):
            terminals.jump('123-4')
        output.assert_not_called()

    @patch('terminals.time.sleep')
    @patch('terminals.output',side_effect=['device']+['']*10)
    @patch('terminals.tabs',return_value=[dict(key='123-4',number=2)])
    def test_no_shortcut_in_another_app(self, tabs, output, sleep):
        terminals.jump('123-4')
        self.assertNotIn('keycombination',str(output.call_args_list))

    @patch('terminals.output',return_value='')
    @patch('terminals.tabs',return_value=[dict(key='123-4',number=2)])
    def test_offline_fallback(self, tabs, output):
        terminals.jump('123-4')
        self.assertEqual(output.call_args.args[0],'termux-toast')

    @patch('terminals.output',side_effect=['device','com.termux'])
    @patch('terminals.tabs',side_effect=[[dict(key='123-4',number=2)],[dict(key='123-4',number=1)]])
    def test_no_shortcut_after_reordering(self, tabs, output):
        terminals.jump('123-4')
        self.assertNotIn('keycombination',str(output.call_args_list))


if __name__=='__main__':
    unittest.main()
